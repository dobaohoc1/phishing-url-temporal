import { mkdirSync, readFileSync, writeFileSync } from "node:fs";
import { resolve } from "node:path";
import { parseArgs } from "node:util";
import { csv, normalize, processed, project, ranking, sha256, splitData } from "./local_data.mjs";

const {values, positionals} = parseArgs({allowPositionals:true, options:{
  "min-support": {type:"string", default:"20"},
  "max-brands": {type:"string", default:"12"},
  output: {type:"string"},
}});
const raw = resolve(positionals[0] ?? project + "../data/raw/phishtank.csv");
const minSupport = Number(values["min-support"]), maxBrands = Number(values["max-brands"]);
if (![minSupport,maxBrands].every(n => Number.isSafeInteger(n) && n > 0) ||
    positionals.length > 1 || ((minSupport !== 20 || maxBrands !== 12) && !values.output)) {
  throw Error("Cần support dương, giới hạn brand dương và --output riêng khi đổi cấu hình");
}
const aliases = {
  "amazon.com": ["amazon"], allegro: ["allegro"], microsoft: ["microsoft", "office365", "outlook"],
  "internal revenue service": ["irs", "internalrevenue"], "société générale": ["societegenerale"],
  "sumitomo mitsui banking corporation": ["smbc", "sumitomomitsui"],
};
const clean = value => value.normalize("NFKD").toLowerCase().replace(/[^a-z0-9]/g, "");
const byUrl = new Map();
for (const row of csv(raw)) {
  const brand = row.target?.trim().toLowerCase();
  if (row.verified?.toLowerCase() !== "yes" || !brand || /^(other|unknown|none|n\/a|-)$/.test(brand)) continue;
  // Ghép nhãn cùng URL và thời điểm xác minh, tránh lấy nhãn tương lai.
  const key = JSON.stringify([normalize(row.url), row.verification_time.trim()]);
  if (!byUrl.has(key)) byUrl.set(key, new Set());
  byUrl.get(key).add(brand);
}

const dimensions = 8192;
function grams(urls) {
  const ids = new Set();
  for (const url of urls) {
    const text = "^" + normalize(url).slice(0, 200) + "$";
    for (let i = 0; i < text.length; i++) {
      let hash = 2166136261;
      for (let n = 1; n <= 5 && i + n <= text.length; n++) {
        hash = Math.imul(hash ^ text.charCodeAt(i + n - 1), 16777619);
        if (n >= 3) ids.add(hash & (dimensions - 1));
      }
    }
  }
  return [...ids];
}

function domains(rows) {
  const grouped = new Map();
  for (const row of rows) {
    if (!row.label || !row.domain) continue;
    const targets = byUrl.get(JSON.stringify([normalize(row.url), row.time]));
    if (!grouped.has(row.domain)) grouped.set(row.domain, {urls: [], targets: new Set()});
    const entry = grouped.get(row.domain);
    entry.urls.push(row.url);
    for (const target of targets ?? []) entry.targets.add(target);
  }
  const annotated = [...grouped.values()].filter(item => item.targets.size);
  return {all: grouped.size, annotated};
}

function fit(rows, ys, seed) {
  let randomState = seed;
  const random = () => (randomState = (Math.imul(randomState, 1664525) + 1013904223) >>> 0) / 4294967296;
  const weights = new Float64Array(dimensions);
  let intercept = 0;
  const positiveWeight = Math.sqrt((ys.length - ys.reduce((a, b) => a + b, 0)) / ys.reduce((a, b) => a + b, 0));
  const sigmoid = value => 1 / (1 + Math.exp(-value));
  function score(ids) {
    let sum = 0;
    for (const id of ids) sum += weights[id];
    return sigmoid(intercept + sum / Math.sqrt(ids.length || 1));
  }
  const order = rows.map((_, i) => i);
  for (let epoch = 0; epoch < 24; epoch++) {
    for (let i = order.length - 1; i > 0; i--) {
      const j = Math.floor(random() * (i + 1));
      [order[i], order[j]] = [order[j], order[i]];
    }
    const rate = 0.18 / Math.sqrt(1 + epoch / 6);
    for (const i of order) {
      const ids = rows[i].ids;
      const error = rate * (score(ids) - ys[i]) * (ys[i] ? positiveWeight : 1);
      intercept -= error;
      const update = error / Math.sqrt(ids.length || 1);
      for (const id of ids) weights[id] -= update + rate * 0.0001 * weights[id];
    }
  }
  return score;
}

const thresholdGrid = Array.from({length: 19}, (_, i) => (i + 1) * 0.05);
function f1(labels, scores, thresholds) {
  let tp = 0, fp = 0, fn = 0;
  for (let i = 0; i < labels.length; i++) {
    if (scores[i] >= thresholds[i]) { if (labels[i]) tp++; else fp++; }
    else if (labels[i]) fn++;
  }
  return 2 * tp / (2 * tp + fp + fn || 1);
}
const avg = values => values.length ? values.reduce((a, b) => a + b, 0) / values.length : null;

const split = splitData();
const groups = ["train", "valid", "test"].map(key => domains(split[key]));
const trainLabels = new Map();
for (const row of groups[0].annotated) {
  for (const target of row.targets) trainLabels.set(target, (trainLabels.get(target) ?? 0) + 1);
}
const brands = [...trainLabels].filter(([, count]) => count >= minSupport)
  .sort(([a, ac], [b, bc]) => bc - ac || a.localeCompare(b)).slice(0, maxBrands).map(([brand]) => brand);
if (!brands.length) throw new Error("Không đủ nhãn đã quan sát trong tập train");
const known = new Set(brands);
const data = groups.map(({annotated}) => annotated.map(({urls, targets}) => ({
  targets, ids: grams(urls), text: urls.map(clean),
})));

function assess(seed, keyword) {
  const all = brands.map(brand => {
    const [train, valid, test] = data.map(rows => rows.map(row => Number(row.targets.has(brand))));
    const names = aliases[brand] ?? [clean(brand)];
    const model = keyword ? null : fit(data[0], train, seed);
    const scores = row => keyword ? Number(row.text.some(url => names.some(name => url.includes(name)))) : model(row.ids);
    const valScores = data[1].map(scores), testScores = data[2].map(scores);
    const valF1 = candidate => f1(valid, valScores, Array(valid.length).fill(candidate));
    let threshold = 0.5;
    if (!keyword && valid.some(Boolean)) {
      threshold = thresholdGrid.reduce((best, next) => valF1(next) > valF1(best) ? next : best, 0.5);
    }
    const thresholds = Array(test.length).fill(threshold);
    return {brand, trainSupport: train.reduce((a,b) => a+b, 0), validationSupport: valid.reduce((a,b) => a+b, 0),
      support: test.reduce((a,b) => a+b, 0), threshold, ap: ranking(test, testScores).ap,
      f1: f1(test, testScores, thresholds), test, testScores, thresholds};
  });
  const y = all.flatMap(row => row.test), p = all.flatMap(row => row.testScores);
  const supported = all.filter(row => row.support > 0);
  const multi = data[2].flatMap((unused, index) => {
    const truth = all.filter(row => row.test[index] === 1);
    if (truth.length < 2) return [];
    const predicted = all.filter(row => row.testScores[index] >= row.threshold);
    const intersection = truth.filter(row => predicted.includes(row)).length;
    return [{trueLabels: truth.length, predictedLabels: predicted.length, intersection,
      jaccard: intersection / (truth.length + predicted.length - intersection),
      exact: Number(intersection === truth.length && intersection === predicted.length)}];
  });
  return {seed, microAp: ranking(y, p).ap, microF1: f1(y, p, all.flatMap(row => row.thresholds)),
    macroAp: avg(supported.map(row => row.ap)), macroF1: avg(supported.map(row => row.f1)),
    supportedBrands: supported.length,
    multiLabelTest: {n:multi.length, exactMatch:avg(multi.map(row => row.exact)),
      jaccard:avg(multi.map(row => row.jaccard)), cases:multi},
    perBrand: all.map(({test, testScores, thresholds, ...row}) => row)};
}

const output = {
  dataset: JSON.parse(readFileSync(project + "data/processed/source_manifest.json", "utf8")),
  dataSha256: sha256(processed), rawSha256: sha256(raw),
  codeSha256: sha256(new URL(import.meta.url)),
  labelConfig: {minSupport, maxBrands, labels: brands.length, vocabularyFitOn: "train"},
  split: Object.fromEntries(["train", "valid", "test"].map((key, i) => [key, {
    rows: split[key].length, start: split[key][0].time, end: split[key].at(-1).time,
    domains: new Set(split[key].map(row => row.domain)).size,
    annotated: groups[i].annotated.length, phishingDomains: groups[i].all,
    multiLabel: data[i].filter(row => [...row.targets].filter(label => known.has(label)).length > 1).length,
    withKnownLabel: data[i].filter(row => [...row.targets].some(label => known.has(label))).length,
  }])),
  cuts: split.cuts, strictCuts: split.strictCuts, dedup: split.dedup, dropped: split.dropped,
  keyword: assess(null, true), learned: [42, 7, 123].map(seed => assess(seed, false)),
};
mkdirSync(project + "reports", {recursive: true});
writeFileSync(resolve(values.output ?? project + "reports/brand_metrics.json"), JSON.stringify(output, null, 2) + "\n");
console.log(JSON.stringify({split: output.split, cuts: output.cuts, strictCuts: output.strictCuts,
  keyword: output.keyword.microAp, learned: output.learned.map(row => [row.seed, row.microAp, row.microF1])}, null, 2));
