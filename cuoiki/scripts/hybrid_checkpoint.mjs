import { zipEntries } from "./read_zip.mjs";

const hidden = 96, channels = 192, embedding = 64, length = 200;
const kernels = [3, 5, 7];
const sig = value => 1 / (1 + Math.exp(-value));
const vector = size => new Float64Array(size);

function affine(weights, bias, input) {
  const out = vector(bias.length);
  for (let i = 0; i < out.length; i++) {
    let sum = bias[i];
    for (let j = 0; j < input.length; j++) sum += weights[i * input.length + j] * input[j];
    out[i] = sum;
  }
  return out;
}

export function loadHybrid(path) {
  const zip = zipEntries(path);
  const metadata = [...zip.keys()].find(name => name.endsWith("/data.pkl"));
  const prefix = metadata.replace(/data\.pkl$/, "");
  const description = zip.get(metadata)().toString("latin1");
  const names = ["emb.weight", ...kernels.flatMap((_, i) => ["weight", "bias"].map(state => "convs." + i + "." + state)),
    ...["", "_reverse"].flatMap(suffix => ["weight_ih", "weight_hh", "bias_ih", "bias_hh"].map(key => "lstm." + key + "_l0" + suffix)),
    "att.weight", "att.bias", "lex.0.weight", "lex.0.bias", "head.0.weight", "head.0.bias", "head.3.weight", "head.3.bias"];
  let previous = 0;
  const sizes = [68*64, 64*64*3, 64, 64*64*5, 64, 64*64*7, 64,
    384*192, 384*96, 384, 384, 384*192, 384*96, 384, 384,
    192, 1, 64*20, 64, 128*256, 128, 128, 1];
  // Chỉ đọc float tensor của checkpoint đã biết. Không thực thi pickle.
  const tensors = names.map((name, i) => {
    const position = description.indexOf(name, previous);
    if (position < 0) throw new Error("Checkpoint không khớp kiến trúc Hybrid legacy");
    previous = position + name.length;
    const bytes = zip.get(prefix + "data/" + i)();
    if (bytes.length !== 4 * sizes[i]) throw new Error("Kích thước tensor không khớp: " + name);
    return Float64Array.from({length: sizes[i]}, (_, j) => bytes.readFloatLE(j * 4));
  });
  const [emb,,,,,,, wi, wh, bi, bh, wir, whr, bir, bhr, att, ab, lw, lb, w0, b0, w1, b1] = tensors;

  function recurrent(input, reverse, gradient) {
    const [wInput, wHidden, bInput, bHidden] = reverse ? [wir, whr, bir, bhr] : [wi, wh, bi, bh];
    const at = step => reverse ? length - 1 - step : step;
    const states = vector(length * hidden), cells = vector(length * hidden);
    const gates = gradient ? vector(length * hidden * 4) : null;
    const a = vector(hidden * 4);
    for (let step = 0; step < length; step++) {
      const t = at(step), prev = step ? at(step - 1) * hidden : -1;
      for (let i = 0; i < a.length; i++) {
        let sum = bInput[i] + bHidden[i];
        for (let j = 0; j < channels; j++) sum += wInput[i * channels + j] * input[t * channels + j];
        if (prev >= 0) {
          for (let j = 0; j < hidden; j++) sum += wHidden[i * hidden + j] * states[prev + j];
        }
        a[i] = i >= hidden * 2 && i < hidden * 3 ? Math.tanh(sum) : sig(sum);
      }
      if (gates) gates.set(a, t * a.length);
      for (let j = 0; j < hidden; j++) {
        const cell = a[j] * a[2 * hidden + j] + (prev >= 0 ? a[hidden + j] * cells[prev + j] : 0);
        cells[t * hidden + j] = cell;
        states[t * hidden + j] = a[3 * hidden + j] * Math.tanh(cell);
      }
    }
    function backward(dState, dInput) {
      let dh = vector(hidden), dc = vector(hidden);
      for (let step = length - 1; step >= 0; step--) {
        const t = at(step), prev = step ? at(step - 1) * hidden : -1;
        const index = t * hidden;
        const nextH = vector(hidden);
        for (let j = 0; j < hidden; j++) {
          const i = gates[4 * index + j], f = gates[4 * index + hidden + j];
          const g = gates[4 * index + 2 * hidden + j], o = gates[4 * index + 3 * hidden + j];
          const c = Math.tanh(cells[index + j]), hGrad = dh[j] + dState[t * channels + (reverse ? hidden : 0) + j];
          const cGrad = dc[j] + hGrad * o * (1 - c * c);
          a[j] = cGrad * g * i * (1 - i);
          a[hidden + j] = prev >= 0 ? cGrad * cells[prev + j] * f * (1 - f) : 0;
          a[2 * hidden + j] = cGrad * i * (1 - g * g);
          a[3 * hidden + j] = hGrad * c * o * (1 - o);
          dc[j] = cGrad * f;
        }
        for (let i = 0; i < a.length; i++) {
          for (let j = 0; j < channels; j++) dInput[t * channels + j] += a[i] * wInput[i * channels + j];
          for (let j = 0; j < hidden; j++) nextH[j] += a[i] * wHidden[i * hidden + j];
        }
        dh = nextH;
      }
    }
    return {states, backward};
  }

  function predict(embedded, maskLength, lexical, variant = "full", gradient = false) {
    const conv = vector(length * channels);
    for (let group = 0; group < kernels.length; group++) {
      if (variant === "hide_kernel7" && group === 2) continue;
      const k = kernels[group], weights = tensors[1 + 2 * group], bias = tensors[2 + 2 * group];
      for (let t = 0; t < length; t++) {
        for (let f = 0; f < 64; f++) {
          let sum = bias[f];
          for (let q = 0; q < k; q++) {
            const s = t + q - Math.floor(k / 2);
            if (s < 0 || s >= length) continue;
            for (let d = 0; d < embedding; d++) sum += weights[(f * embedding + d) * k + q] * embedded[s * embedding + d];
          }
          conv[t * channels + 64 * group + f] = Math.max(0, sum);
        }
      }
    }
    const fw = recurrent(conv, false, gradient), bw = recurrent(conv, true, gradient);
    const states = vector(length * channels), attn = vector(maskLength);
    for (let t = 0; t < maskLength; t++) {
      states.set(fw.states.subarray(t * hidden, (t + 1) * hidden), t * channels);
      states.set(bw.states.subarray(t * hidden, (t + 1) * hidden), t * channels + hidden);
      let sum = ab[0];
      for (let d = 0; d < channels; d++) sum += att[d] * states[t * channels + d];
      attn[t] = variant === "use_mean" ? 0 : sum;
    }
    const max = Math.max(...attn);
    let den = 0;
    for (let t = 0; t < maskLength; t++) { attn[t] = Math.exp(attn[t] - max); den += attn[t]; }
    const pooled = vector(channels + 64);
    for (let t = 0; t < maskLength; t++) {
      attn[t] /= den;
      for (let d = 0; d < channels; d++) pooled[d] += attn[t] * states[t * channels + d];
    }
    if (variant !== "zero_lexical") pooled.set(affine(lw, lb, lexical).map(v => Math.max(0, v)), channels);
    const h = affine(w0, b0, pooled);
    const logit = affine(w1, b1, h.map(v => Math.max(0, v)))[0];
    if (!gradient) return {logit, attn};
    const dPool = vector(channels), dStates = vector(length * channels);
    for (let i = 0; i < h.length; i++) {
      if (h[i] > 0) for (let j = 0; j < channels; j++) dPool[j] += w1[i] * w0[i * pooled.length + j];
    }
    for (let t = 0; t < maskLength; t++) {
      let dScore = 0;
      for (let j = 0; j < channels; j++) dScore += dPool[j] * (states[t * channels + j] - pooled[j]);
      for (let j = 0; j < channels; j++) dStates[t * channels + j] = attn[t] * (dPool[j] + dScore * att[j]);
    }
    const dConv = vector(length * channels), dEmb = vector(length * embedding);
    fw.backward(dStates, dConv);
    bw.backward(dStates, dConv);
    for (let group = 0; group < kernels.length; group++) {
      const k = kernels[group], weights = tensors[1 + 2 * group];
      for (let t = 0; t < length; t++) {
        for (let f = 0; f < 64; f++) {
          const index = t * channels + 64 * group + f;
          if (conv[index] <= 0) continue;
          for (let q = 0; q < k; q++) {
            const s = t + q - Math.floor(k / 2);
            if (s < 0 || s >= length) continue;
            for (let d = 0; d < embedding; d++) dEmb[s * embedding + d] += dConv[index] * weights[(f * embedding + d) * k + q];
          }
        }
      }
    }
    return {logit, attn, dEmb};
  }

  function encode(ids) {
    const out = vector(length * embedding);
    ids.forEach((id, position) => out.set(emb.subarray(id * embedding, (id + 1) * embedding), position * embedding));
    return out;
  }
  return {encode, predict, embedding};
}
