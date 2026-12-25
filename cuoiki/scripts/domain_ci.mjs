import { readFileSync, writeFileSync } from "node:fs";
import { csv, parts, project } from "./local_data.mjs";

const models = ["hybrid", "patch_transformer"];
const seed = 42;
const repetitions = 2000;
const inputs = models.map(model => {
  const dir = project + "runs/main_" + model + "_s42/";
  return {
    rows: csv(dir + "test_predictions.csv"),
    metrics: JSON.parse(readFileSync(dir + "metrics.json", "utf8")),
  };
});
const [a, b] = inputs;
if (a.rows.length !== b.rows.length || a.rows.length !== 14145 ||
    a.metrics.meta.data_sha256 !== b.metrics.meta.data_sha256) {
  throw Error("Hai run phải dùng cùng test nghiêm ngặt");
}
const clusters = new Map();
const clusterIds = new Int32Array(a.rows.length);
const labels = new Uint8Array(a.rows.length);
for (const [i, row] of a.rows.entries()) {
  const paired = b.rows[i];
  if (row.url !== paired.url || row.label !== paired.label ||
      row.verification_time !== paired.verification_time || !["0", "1"].includes(row.label)) {
    throw Error("Sai thứ tự hoặc nhãn của URL ghép cặp");
  }
  const {domain} = parts(row.url);
  if (!clusters.has(domain)) clusters.set(domain, clusters.size);
  clusterIds[i] = clusters.get(domain);
  labels[i] = Number(row.label);
}
if (clusters.size !== 13392) throw Error("Số cụm không khớp split nghiêm ngặt");

const ranked = inputs.map(({rows, metrics}) => {
  const probs = rows.map(row => Number(row.prob));
  if (probs.some(p => !Number.isFinite(p) || p < 0 || p > 1)) throw Error("Xác suất lỗi");
  const indices = probs.map((_, i) => i).sort((i, j) => probs[j] - probs[i]);
  return {indices, probs, threshold: metrics.test.threshold};
});

function evaluate({indices, probs, threshold}, weights, positives, negatives) {
  let tp = 0, fp = 0, previousTp = 0, ap = 0, lockedTp = 0, lockedFp = 0;
  for (let k = 0; k < indices.length; k++) {
    const index = indices[k], weight = weights[clusterIds[index]];
    if (labels[index]) tp += weight;
    else fp += weight;
    if (probs[index] >= threshold) {
      lockedTp = tp;
      lockedFp = fp;
    }
    if (k + 1 === indices.length || probs[index] !== probs[indices[k + 1]]) {
      if (tp > previousTp) ap += (tp - previousTp) * (tp / (tp + fp)) / positives;
      previousTp = tp;
    }
  }
  return [ap, lockedTp / positives, lockedFp / negatives];
}

let state = seed;
function nextDomain() {
  state = (Math.imul(1664525, state) + 1013904223) >>> 0;
  return Math.floor(state * clusters.size / 2 ** 32);
}
const weights = new Uint32Array(clusters.size);
const metricNames = ["auprc", "lockedRecall", "lockedFpr"];
const scores = [[], [], []];
function measure(weight) {
  let positives = 0, negatives = 0;
  for (const [i, label] of labels.entries()) {
    if (label) positives += weight[clusterIds[i]];
    else negatives += weight[clusterIds[i]];
  }
  if (!positives || !negatives) throw Error("Mẫu bootstrap thiếu lớp");
  const [hybrid, patch] = ranked.map(model => evaluate(model, weight, positives, negatives));
  return [hybrid, patch, hybrid.map((value, i) => value - patch[i])];
}
weights.fill(1);
const point = measure(weights);
for (let i = 0; i < repetitions; i++) {
  weights.fill(0);
  for (let j = 0; j < clusters.size; j++) weights[nextDomain()]++;
  measure(weights).forEach((values, k) => scores[k].push(values));
}

function percentile(sorted, q) {
  const index = q * (sorted.length - 1);
  const lower = Math.floor(index);
  return sorted[lower] + (sorted[Math.ceil(index)] - sorted[lower]) * (index - lower);
}
const result = {
  seed, repetitions, rows: a.rows.length, domains: clusters.size,
  dataSha256: a.metrics.meta.data_sha256,
  method: "Paired percentile bootstrap by heuristic eTLD+1; two fixed seed-42 checkpoints; thresholds fixed on validation.",
  results: Object.fromEntries([...models, "hybrid_minus_patch"].map((model, k) => [
    model, Object.fromEntries(metricNames.map((metric, j) => {
      const sorted = scores[k].map(sample => sample[j]).sort((x, y) => x - y);
      return [metric, {estimate: point[k][j], ci95: [percentile(sorted, 0.025), percentile(sorted, 0.975)]}];
    })),
  ])),
};
writeFileSync(project + "reports/domain_ci.json", JSON.stringify(result, null, 2) + "\n");
console.log(JSON.stringify(result, null, 2));
