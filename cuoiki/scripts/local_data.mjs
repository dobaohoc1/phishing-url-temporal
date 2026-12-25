import { readFileSync } from "node:fs";
import { createHash } from "node:crypto";
import { fileURLToPath } from "node:url";

export const project = fileURLToPath(new URL("../", import.meta.url));
export const processed = project + "data/processed/dataset.csv";

export function csv(path) {
  const source = readFileSync(path, "utf8").replace(/^\uFEFF/, "");
  const rows = [];
  let fields = [], field = "", quoted = false;
  for (let i = 0; i < source.length; i++) {
    const ch = source[i];
    if (ch === '"') {
      if (quoted && source[i + 1] === '"') { field += ch; i++; }
      else quoted = !quoted;
    } else if (!quoted && ch === ",") {
      fields.push(field);
      field = "";
    } else if (!quoted && ch === "\n") {
      rows.push([...fields, field.replace(/\r$/, "")]);
      fields = [];
      field = "";
    } else field += ch;
  }
  if (field || fields.length) rows.push([...fields, field.replace(/\r$/, "")]);
  const header = rows.shift();
  return rows.map(row => Object.fromEntries(header.map((name, i) => [name, row[i] ?? ""])));
}

export const sha256 = path => createHash("sha256").update(readFileSync(path)).digest("hex");
export const normalize = value => value.trim().toLowerCase().split("#", 1)[0].replace(/\/$/, "");

const dataCode = readFileSync(project + "src/phishing_dl/data.py", "utf8");
const suffixCode = dataCode.match(/TWO_LEVEL = \{([\s\S]*?)\}/)[1];
const suffixes = new Set([...suffixCode.matchAll(/"([^"]+)"/g)].map(match => match[1]));

export function parts(url) {
  // Dùng chuỗi gốc để giữ percent-encoding, Unicode và dấu chấm cuối host.
  const match = url.match(/^(?:[a-z][a-z\d+.-]*:)?\/\/([^/?#]*)([^?#]*)/i);
  const authority = (match?.[1] ?? "").split("@").at(-1);
  const host = (authority.startsWith("[")
    ? (authority.match(/^\[([^\]]+)\]/)?.[1] ?? "")
    : authority.split(":")[0]).toLowerCase();
  const labels = host.split(".");
  const suffix = labels.slice(-2).join(".");
  return { host, domain: suffixes.has(suffix) ? labels.slice(-3).join(".") : suffix, path: match?.[2] || "/" };
}

export function splitData() {
  const rows = csv(processed);
  const urlKeys = new Set(), domainPaths = new Set(), kept = [];
  for (const row of rows) {
    row.url = row.url.trim();
    row.time = row.verification_time.trim();
    if (!row.url || !["0", "1"].includes(row.label) || !row.time) continue;
    row.label = Number(row.label);
    const {domain, path} = parts(row.url);
    const key = normalize(row.url), domainPath = domain + "|" + path;
    if (urlKeys.has(key) || domainPaths.has(domainPath)) continue;
    urlKeys.add(key);
    domainPaths.add(domainPath);
    kept.push({...row, domain});
  }
  kept.sort((a, b) => a.time < b.time ? -1 : Number(a.time > b.time));
  let i = Math.floor(kept.length * 0.7), j = Math.floor(kept.length * (0.7 + 0.15));
  const cuts = [i, j];
  while (kept[i - 1]?.time === kept[i]?.time && i < kept.length) i++;
  j = Math.max(i, j);
  while (kept[j - 1]?.time === kept[j]?.time && j < kept.length) j++;
  const train = kept.slice(0, i);
  const seen = new Set(train.map(row => row.domain));
  const valid = kept.slice(i, j).filter(row => !seen.has(row.domain));
  valid.forEach(row => seen.add(row.domain));
  const test = kept.slice(j).filter(row => !seen.has(row.domain));
  return {train, valid, test, rows: rows.length, dedup: rows.length - kept.length,
    dropped: kept.length - train.length - valid.length - test.length, cuts, strictCuts: [i, j]};
}

export function ranking(labels, scores) {
  const order = scores.map((_, i) => i).sort((a, b) => scores[b] - scores[a]);
  const positives = labels.reduce((a, b) => a + b, 0), negatives = labels.length - positives;
  let tp = 0, fp = 0, prevTpr = 0, prevFpr = 0, ap = 0, auc = 0, recallAt1 = 0;
  const curve = [[0, 0, 1]];
  for (let i = 0; i < order.length;) {
    const score = scores[order[i]];
    do {
      if (labels[order[i]] === 1) tp++; else fp++;
      i++;
    } while (i < order.length && scores[order[i]] === score);
    const tpr = tp / (positives || 1), fpr = fp / (negatives || 1), precision = tp / i;
    ap += (tpr - prevTpr) * precision;
    auc += (fpr - prevFpr) * (tpr + prevTpr) / 2;
    if (fpr <= 0.01) recallAt1 = tpr;
    curve.push([fpr, tpr, precision]);
    prevTpr = tpr; prevFpr = fpr;
  }
  return {ap: positives ? ap : null, auc: positives && negatives ? auc : null,
    recallAt1: positives && negatives ? recallAt1 : null, curve};
}
