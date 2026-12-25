import { readFileSync, writeFileSync } from "node:fs";
import { csv, parts, processed, project, ranking, sha256, splitData } from "./local_data.mjs";

const source = project + "../java/src/phishing/ML.java";
const manifest = project + "data/processed/source_manifest.json";
const keywords = [...readFileSync(source, "utf8").match(/RULE_BRANDS\s*=\s*\{([^}]+)\}/)[1]
  .matchAll(/"([^"]+)"/g)].map(match => match[1]);
function score(row) {
  const url = row.url.toLowerCase(), {host} = parts(row.url);
  const ip = host.split(".");
  const ipv4 = ip.length === 4 && ip.every(octet => /^\d+$/.test(octet) && Number(octet) <= 255);
  let points = 2 * keywords.filter(keyword => url.includes(keyword)).length;
  points += 3 * Number(ipv4) + 1.5 * Number(url.includes("@"));
  points += Number(url.split("-").length >= 4) + Number(url.length > 75) + Number(!url.startsWith("https"));
  points += 0.5 * Number(host.split(".").length >= 4);
  return points;
}
function counts(rows, scores, threshold) {
  const result = {tp: 0, fp: 0, fn: 0, tn: 0};
  rows.forEach(({label}, i) => {
    const key = scores[i] >= threshold ? (label ? "tp" : "fp") : (label ? "fn" : "tn");
    result[key]++;
  });
  return result;
}
const {train, valid, test} = splitData();
const reference = csv(project + "runs/main_hybrid_s42/test_predictions.csv");
if (test.length !== reference.length || !test.every((row, i) =>
  row.url === reference[i].url && row.label === Number(reference[i].label) &&
  row.time === reference[i].verification_time)) throw Error("Sai split so với Hybrid");

const valScores = valid.map(score), testScores = test.map(score);
const candidates = [...new Set(valScores)].sort((a, b) => a - b);
candidates.push(candidates.at(-1) + 0.5);
const threshold = candidates.find(value => {
  const {fp, tn} = counts(valid, valScores, value);
  return fp / (fp + tn) <= 0.01;
});
const {fp: valFp, tn: valTn} = counts(valid, valScores, threshold);
const {ap, auc, recallAt1} = ranking(test.map(row => row.label), testScores);
const {tp, fp, fn, tn} = counts(test, testScores, threshold);
const result = {
  model: "rule", train: train.length, validation: valid.length, test: test.length,
  dataset: JSON.parse(readFileSync(manifest, "utf8")), dataSha256: sha256(processed),
  javaReferenceSha256: sha256(source), scriptSha256: sha256(new URL(import.meta.url)), threshold,
  validationFpr: valFp / (valFp + valTn),
  metrics: {auprc: ap, auroc: auc, recallAt1, precision: tp / (tp + fp), recall: tp / (tp + fn),
    fpr: fp / (fp + tn), f1: 2 * tp / (2 * tp + fp + fn), tp, fp, fn, tn},
};
writeFileSync(project + "reports/rule_baseline.json", JSON.stringify(result, null, 2) + "\n");
console.log(JSON.stringify({threshold, validationFpr:result.validationFpr, ...result.metrics}));
