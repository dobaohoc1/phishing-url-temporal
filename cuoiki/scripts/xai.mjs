import { readFileSync, writeFileSync } from "node:fs";
import { createHash } from "node:crypto";
import { resolve, join } from "node:path";
import { csv, parts, project, processed, ranking, sha256, splitData } from "./local_data.mjs";
import { loadHybrid } from "./hybrid_checkpoint.mjs";

const run = resolve(process.argv[2] ?? project + "runs/main_hybrid_s42");
const resultPath = resolve(process.argv[3] ?? project + "reports/xai_strict_metrics.json");
const modelPath = join(run, "model.pt");
const model = loadHybrid(modelPath);
const {meta, test} = JSON.parse(readFileSync(join(run, "metrics.json"), "utf8"));
const split = splitData();
const vocab = new Map([["<pad>", 0], ["<unk>", 1]]);
for (const {url} of split.train) for (const ch of url.toLowerCase()) if (!vocab.has(ch)) vocab.set(ch, vocab.size);
if (vocab.size !== meta.vocab_size || split.train.length !== meta.n_train || meta.lex_dim !== 20) {
  throw new Error("Vocabulary/split không khớp checkpoint");
}
const brands = ["paypal", "apple", "google", "facebook", "amazon", "microsoft", "bank", "secure", "login", "verify"];
function features(url) {
  const lower = url.toLowerCase(), {host, path} = parts(url);
  const count = ch => lower.split(ch).length - 1;
  const chars = [...lower], n = chars.length;
  const digits = chars.filter(ch => /[\p{Nd}\p{No}]/u.test(ch)).length;
  const tally = {};
  for (const ch of chars) if (ch.codePointAt(0) < 256) tally[ch] = (tally[ch] ?? 0) + 1;
  const entropy = -Object.values(tally).reduce((sum, value) => sum + value / n * Math.log2(value / n), 0);
  const ipParts = host.split(".");
  const ip = ipParts.length === 4 && ipParts.every(v => /^\d+$/.test(v) && Number(v) <= 255);
  return [n, [...host].length, [...path].length, ...[...".-_/ ?=%@".replace(" ", "")].map(count),
    digits, digits / n, entropy, host.split(".").length - 1, Number(ip), Number(host.includes(":")),
    Number(lower.includes("@")), Number(lower.startsWith("https")), brands.filter(brand => lower.includes(brand)).length];
}
const trainLex = split.train.map(row => features(row.url));
const mu = trainLex[0].map((_, j) => trainLex.reduce((sum, row) => sum + row[j], 0) / trainLex.length);
const sigma = mu.map((mean, j) => Math.sqrt(trainLex.reduce((sum, row) => sum + (row[j] - mean) ** 2, 0) / trainLex.length) + 1e-9);
const sigmoid = logit => 1 / (1 + Math.exp(-logit / test.temperature));
const predictions = csv(join(run, "test_predictions.csv")).map(row => ({
  ...row, label: Number(row.label), prob: Number(row.prob),
})).filter(row => row.url.length <= 200);
const threshold = meta.threshold_at_1fpr;
const cohort = [["TP", 1, true], ["FP", 0, true], ["FN", 1, false], ["TN", 0, false]];
const variants = ["zero_lexical", "use_mean", "hide_kernel7"];
const output = { run: run.split(/[\\/]/).at(-1), seed: meta.seed,
  checkpointSha256: sha256(modelPath), dataSha256: sha256(processed),
  method: "Original mask and lexical held fixed for embedding occlusion and IG. Ablation operates at inference.",
  steps: 192, maxReplayError: 0, cases: [] };
const highest = (values, k) => [...values].map((value, position) => ({position: position + 1, value}))
  .sort((a, b) => Math.abs(b.value) - Math.abs(a.value)).slice(0, k);

for (const [category, truth, positive] of cohort) {
  const samples = predictions.filter(row => row.label === truth && (row.prob >= threshold) === positive)
    .sort((a, b) => Math.abs(a.prob - threshold) - Math.abs(b.prob - threshold));
  let chosen;
  for (const row of samples.slice(0, 12)) {
    const text = [...row.url.toLowerCase()].slice(0, 200);
    const embedding = model.encode(text.map(ch => vocab.get(ch) ?? 1));
    const lexical = features(row.url).map((value, i) => (value - mu[i]) / sigma[i]);
    const replay = model.predict(embedding, text.length, lexical);
    const probability = sigmoid(replay.logit);
    const error = Math.abs(probability - row.prob);
    if (error <= 0.002 && (probability >= threshold) === positive) {
      chosen = {row, text, embedding, lexical, replay, probability, error};
      break;
    }
  }
  if (!chosen) throw new Error("Không tìm thấy mẫu replay tin cậy cho " + category);
  const {row, text, embedding, lexical, replay, probability, error} = chosen;
  const {embedding: width} = model;
  const attribution = new Float64Array(text.length);
  const base = model.predict(new Float64Array(embedding.length), text.length, lexical).logit;
  for (let i = 0; i < output.steps; i++) {
    const point = embedding.map(value => value * (i + 0.5) / output.steps);
    const {dEmb} = model.predict(point, text.length, lexical, "full", true);
    for (let j = 0; j < attribution.length * width; j++) {
      attribution[Math.floor(j / width)] += embedding[j] * dEmb[j] / output.steps;
    }
  }
  const logitDifference = replay.logit - base;
  const completenessError = attribution.reduce((sum, v) => sum + v, 0) - logitDifference;
  const windows = [];
  for (let i = 0; i < text.length; i += 5) {
    const occluded = embedding.slice();
    occluded.fill(0, i * width, Math.min(text.length, i + 5) * width);
    windows.push({start: i + 1, end: Math.min(i + 5, text.length),
      deltaProbability: probability - sigmoid(model.predict(occluded, text.length, lexical).logit)});
  }
  windows.sort((a, b) => Math.abs(b.deltaProbability) - Math.abs(a.deltaProbability));
  output.maxReplayError = Math.max(output.maxReplayError, error);
  output.cases.push({category, sample: sha256Text(row.url), length: text.length, probability, logged: row.prob,
    logitDifference, completenessError, strongestOcclusion: windows.slice(0, 3),
    strongestIg: highest(attribution, 5), strongestAttention: highest(replay.attn, 5),
    inferenceAblation: Object.fromEntries(variants.map(variant => [
      variant, sigmoid(model.predict(embedding, text.length, lexical, variant).logit),
    ])),
  });
  console.log(category, "p =", probability.toFixed(5), "IG completeness residual =", completenessError.toFixed(5));
}

// Mẫu trải đều theo thời gian trong từng lớp. Tập con cân bằng dùng để chẩn đoán.
const pilot = [0, 1].flatMap(label => {
  const pool = predictions.filter(row => row.label === label);
  return Array.from({length: 48}, (_, i) => pool[Math.floor((i + 0.5) * pool.length / 48)]);
});
const pilotScores = Object.fromEntries(["full", ...variants].map(key => [key, []]));
for (const row of pilot) {
  const text = [...row.url.toLowerCase()].slice(0, 200);
  const embedding = model.encode(text.map(ch => vocab.get(ch) ?? 1));
  const lexical = features(row.url).map((value, i) => (value - mu[i]) / sigma[i]);
  for (const key of Object.keys(pilotScores)) {
    pilotScores[key].push(sigmoid(model.predict(embedding, text.length, lexical, key).logit));
  }
}
const pilotLabels = pilot.map(row => row.label);
output.ablation = {n: pilot.length, positives: pilotLabels.reduce((a, b) => a + b, 0),
  maxReplayError: Math.max(...pilotScores.full.map((value, index) => Math.abs(value - pilot[index].prob))),
  results: Object.entries(pilotScores).map(([variant, probabilities]) => {
    const {ap, auc} = ranking(pilotLabels, probabilities);
    let tp = 0, fp = 0, fn = 0;
    probabilities.forEach((value, i) => {
      if (value >= threshold) { if (pilotLabels[i]) tp++; else fp++; }
      else if (pilotLabels[i]) fn++;
    });
    return {variant, ap, auc, f1: 2 * tp / (2 * tp + fp + fn), tp, fp, fn};
  }),
};
if (output.ablation.maxReplayError > 0.002) throw new Error("Sai số replay trên pilot vượt 0,002");
writeFileSync(resultPath, JSON.stringify(output, null, 2) + "\n");

function sha256Text(text) {
  return createHash("sha256").update(text).digest("hex").slice(0, 12);
}
