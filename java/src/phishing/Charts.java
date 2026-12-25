package phishing;

/**
 * Sinh dashboard HTML 1 trang (SVG thuan, khong thu vien ngoai, chay offline).
 * Phan A: chi tiet tung model (PR-curve, ROC-curve, confusion, phan bo diem, drift).
 * Phan B: so sanh cheo (bang, cot nhom, PR/ROC/drift chong lop).
 */
import java.io.*;
import java.util.*;

public final class Charts {

    private static final String[] COLOR = {"#e74c3c", "#f39c12", "#2ecc71", "#8e44ad"};
    private static final int MAXPTS = 400;

    private final List<String> order = new ArrayList<>();
    private final Map<String, String> nameOf = new LinkedHashMap<>();
    private final Map<String, String> colorOf = new LinkedHashMap<>();
    private final Map<String, Map<String, Double>> mean = new LinkedHashMap<>();
    private final Map<String, List<String[]>> preds = new LinkedHashMap<>();
    private final Map<String, Double> thr = new LinkedHashMap<>();

    public void run() throws Exception {
        Map<String, List<Map<String, String>>> groups = new LinkedHashMap<>();
        File runsDir = new File("runs");
        if (runsDir.isDirectory()) {
            for (File d : runsDir.listFiles()) {
                File m = new File(d, "metrics.json");
                if (!m.isFile()) continue;
                Map<String, String> kv = Evaluator.readFlatJson(m.getPath());
                groups.computeIfAbsent(kv.getOrDefault("model_tag", "?"), k -> new ArrayList<>()).add(kv);
            }
        }
        if (groups.isEmpty()) { System.out.println("Chua co runs. Train truoc."); return; }

        // Thu tu hien thi + ten + mau
        String[][] known = {
                {"baseline_rule_based", "Baseline (rule-based)", COLOR[0]},
                {"lexical_logistic_regression", "Bien the (lexical + LR)", COLOR[1]},
                {"ensemble_lexical_tfidf", "Nang cao (ensemble lexical + TF-IDF)", COLOR[2]},
        };
        for (String[] k : known)
            if (groups.containsKey(k[0])) { order.add(k[0]); nameOf.put(k[0], k[1]); colorOf.put(k[0], k[2]); }
        for (String t : groups.keySet())
            if (!order.contains(t)) { order.add(t); nameOf.put(t, t); colorOf.put(t, COLOR[order.size() % COLOR.length]); }

        // Metric trung binh theo model
        for (String t : order) {
            Map<String, Double> mm = new LinkedHashMap<>();
            for (String k : new String[]{"pr_auc", "roc_auc", "r_at_1fpr", "precision", "recall", "f1"})
                mm.put(k, avg(groups.get(t), k));
            mean.put(t, mm);
            preds.put(t, loadPreds(t));
            thr.put(t, thresholdOf(t));
        }

        // Model tot nhat (PR-AUC cao nhat)
        String best = order.get(0);
        for (String t : order) if (mean.get(t).get("pr_auc") > mean.get(best).get("pr_auc")) best = t;

        int nTest = preds.get(best).size();

        StringBuilder h = new StringBuilder();
        h.append("<!DOCTYPE html><html lang=\"vi\"><head><meta charset=\"utf-8\">");
        h.append("<meta name=\"viewport\" content=\"width=device-width,initial-scale=1\">");
        h.append("<title>Phishing URL Temporal — Dashboard</title><style>");
        h.append("body{font-family:Segoe UI,Roboto,Arial,sans-serif;margin:0;background:#eef1f5;color:#1f2d3d}");
        h.append(".wrap{max-width:1000px;margin:auto;padding:24px}");
        h.append("h1{font-size:23px;margin:0 0 4px}.sub{color:#5a6b7b;font-size:13px;margin-bottom:20px}");
        h.append("h2.section{font-size:18px;margin:30px 0 12px;padding-bottom:6px;border-bottom:2px solid #dfe4ea}");
        h.append(".cards{display:flex;gap:14px;flex-wrap:wrap;margin-bottom:8px}");
        h.append(".card{flex:1;min-width:150px;background:#fff;border-radius:10px;padding:14px 16px;box-shadow:0 1px 4px rgba(0,0,0,.08)}");
        h.append(".card .v{font-size:24px;font-weight:700}.card .l{font-size:12px;color:#5a6b7b;margin-top:2px}");
        h.append(".panel{background:#fff;border-radius:10px;padding:16px;margin-bottom:16px;box-shadow:0 1px 4px rgba(0,0,0,.08)}");
        h.append(".panel h3{font-size:15px;margin:0 0 12px}.panel h3 .dot{display:inline-block;width:10px;height:10px;border-radius:50%;margin-right:8px;vertical-align:middle}");
        h.append(".row{display:flex;gap:14px;flex-wrap:wrap}.row>div{flex:1;min-width:420px}");
        h.append("table{border-collapse:collapse;width:100%;font-size:13px}");
        h.append("th,td{padding:8px 10px;text-align:right;border-bottom:1px solid #eef1f4}");
        h.append("th:first-child,td:first-child{text-align:left}");
        h.append("thead th{background:#f0f3f7;color:#2c3e50}");
        h.append(".good{color:#1e8449;font-weight:700}");
        h.append(".cm{width:auto;margin:6px auto;font-size:14px}.cm td,.cm th{padding:9px 22px;text-align:center}");
        h.append(".cm .tp{background:#d5f5e3}.cm .tn{background:#d5f5e3}.cm .fp{background:#fdecea}.cm .fn{background:#fdecea}");
        h.append(".note{font-size:12px;color:#5a6b7b;line-height:1.6}p.note{margin:6px 0}");
        h.append("</style></head><body><div class=\"wrap\">");

        h.append("<h1>Phan loai phishing URL theo thoi gian</h1>");
        h.append("<div class=\"sub\">PhishTank + Tranco &middot; dedup &rarr; temporal group split (overlap domain = 0%) &middot; ");
        h.append("test n=").append(nTest).append(" (moi nhat) &middot; trung binh 3 seeds/model</div>");

        h.append("<div class=\"cards\">");
        h.append(card(fmt3(mean.get(best).get("pr_auc")), "PR-AUC (" + nameOf.get(best) + ")"));
        h.append(card(fmt3(mean.get(best).get("r_at_1fpr")), "R@1%FPR (" + nameOf.get(best) + ")"));
        h.append(card(fmt3(mean.get(best).get("roc_auc")), "ROC-AUC (" + nameOf.get(best) + ")"));
        h.append(card("<span style=\"font-size:16px\">0%</span>", "domain overlap train-test"));
        h.append("</div>");

        // ===== So do chia du lieu =====
        h.append("<div class=\"panel\"><h3>Chia du lieu: random (gay leakage) vs temporal + group (do an)</h3>")
                .append(splitDiagram())
                .append("<p class=\"note\">Split <b>random</b> tron mau theo thoi gian nen cung mot domain lot ca train lan test &rarr; leakage, diem ao. ")
                .append("Do an dung <b>temporal + group (eTLD+1)</b>: train cu &lt; valid &lt; test moi, domain tach biet &rarr; <b>overlap domain train-test = 0%</b>.</p></div>");

        // ===== So do pipeline + ensemble =====
        h.append("<div class=\"panel\"><h3>Kien truc pipeline &amp; model ensemble</h3>")
                .append(pipelineDiagram())
                .append("<p class=\"note\">Tren cung: pipeline tong. Duoi: model nang cao gom 2 nhanh LR (lexical + char n-gram TF-IDF), ")
                .append("hop nhat xac suat theo <b>p = 0,4&middot;p_lex + 0,6&middot;p_tfidf</b> roi cat nguong tai FPR&asymp;1% tren valid.</p></div>");

        // ===== PHAN A: chi tiet tung model =====
        h.append("<h2 class=\"section\">A. Chi tiet tung model</h2>");
        for (String t : order) h.append(modelPanel(t));

        // ===== PHAN B: so sanh =====
        h.append("<h2 class=\"section\">B. So sanh giua cac model</h2>");

        // Bang
        h.append("<div class=\"panel\"><h3>Bang ket qua (trung binh 3 seeds)</h3><table><thead><tr><th>Model</th>");
        for (String mh : new String[]{"PR-AUC", "ROC-AUC", "R@1%FPR", "Precision", "Recall", "F1"})
            h.append("<th>").append(mh).append("</th>");
        h.append("</tr></thead><tbody>");
        for (String t : order) {
            h.append("<tr><td><span class=\"dot\" style=\"background:").append(colorOf.get(t)).append("\"></span>").append(nameOf.get(t)).append("</td>");
            for (String k : new String[]{"pr_auc", "roc_auc", "r_at_1fpr", "precision", "recall", "f1"}) {
                boolean hi = t.equals(best) && (k.equals("pr_auc") || k.equals("r_at_1fpr"));
                h.append("<td class=\"").append(hi ? "good" : "").append("\">").append(fmt3(mean.get(t).get(k))).append("</td>");
            }
            h.append("</tr>");
        }
        h.append("</tbody></table></div>");

        // Cot nhom 4 metric
        double[][] bar = new double[order.size()][4];
        String[] mkeys = {"pr_auc", "roc_auc", "r_at_1fpr", "f1"};
        String[] mlabels = {"PR-AUC", "ROC-AUC", "R@1%FPR", "F1"};
        for (int i = 0; i < order.size(); i++)
            for (int j = 0; j < 4; j++) bar[i][j] = mean.get(order.get(i)).get(mkeys[j]);
        h.append("<div class=\"panel\"><h3>So sanh 4 metric</h3>")
                .append(barMulti(mlabels, names(), colors(), bar)).append("</div>");

        // PR + ROC chong lop
        List<double[][]> prAll = new ArrayList<>(), rocAll = new ArrayList<>();
        for (String t : order) {
            double[][] yp = yp(t);
            if (yp == null) { prAll.add(new double[0][0]); rocAll.add(new double[0][0]); continue; }
            prAll.add(prPoints(yp[0], yp[1]));
            ML.Roc r = ML.rocCurve(toInt(yp[0]), yp[1]);
            rocAll.add(downsample(r.fpr, r.tpr));
        }
        h.append("<div class=\"row\">");
        h.append("<div class=\"panel\"><h3>PR-curve (chong lop)</h3>")
                .append(curve("Recall", "Precision", prAll, names(), colors(), false)).append("</div>");
        h.append("<div class=\"panel\"><h3>ROC-curve (chong lop)</h3>")
                .append(curve("FPR", "TPR", rocAll, names(), colors(), true)).append("</div>");
        h.append("</div>");

        // Drift chong lop
        List<double[]> drifts = new ArrayList<>();
        for (String t : order) drifts.add(bucketPR(t));
        h.append("<div class=\"panel\"><h3>Drift PR-AUC theo thoi gian (chong lop)</h3>")
                .append(driftChart(drifts, names(), colors())).append("</div>");

        // Ghi chu
        h.append("<div class=\"panel\"><h3>Ghi chu</h3><div class=\"note\">");
        h.append("PR-AUC la metric chinh (du lieu mat can bang); R@1%FPR = recall tai FPR 1% (quan trong cho phishing).<br>");
        h.append("Khong dung Accuracy. Duong cong ve tren tap test; khong cat tham so theo test.<br>");
        h.append("Chi tiet: <b>reports/metrics.md</b>, <b>reports/error_analysis.md</b>, <b>reports/paper_repro.md</b>, <b>docs/ban_dich_tyag020.md</b>.");
        h.append("</div></div>");

        h.append("</div></body></html>");

        new File("reports").mkdirs();
        try (Writer w = new OutputStreamWriter(new FileOutputStream("reports/charts.html"), "UTF-8")) {
            w.write(h.toString());
        }
        System.out.println("[ok] -> reports/charts.html (dashboard 1 trang, mo bang trinh duyet)");
    }

    // ---------- Panel tung model ----------
    private String modelPanel(String t) {
        List<String[]> rows = preds.getOrDefault(t, new ArrayList<>());
        StringBuilder h = new StringBuilder();
        h.append("<div class=\"panel\"><h3><span class=\"dot\" style=\"background:").append(colorOf.get(t)).append("\"></span>")
                .append(nameOf.get(t)).append("</h3>");
        // bang metric
        h.append("<table><thead><tr>");
        for (String mh : new String[]{"PR-AUC", "ROC-AUC", "R@1%FPR", "Precision", "Recall", "F1"}) h.append("<th>").append(mh).append("</th>");
        h.append("</tr></thead><tbody><tr>");
        for (String k : new String[]{"pr_auc", "roc_auc", "r_at_1fpr", "precision", "recall", "f1"})
            h.append("<td>").append(fmt3(mean.get(t).get(k))).append("</td>");
        h.append("</tr></tbody></table>");

        if (rows.isEmpty()) { h.append("<p class=\"note\">Khong co test_predictions.csv.</p></div>"); return h.toString(); }

        double[][] data = yp(t);
        double[] yy = data[0], pp = data[1];
        int[] yi = toInt(yy);
        // PR + ROC
        List<double[][]> one = new ArrayList<>();
        one.add(prPoints(yy, pp));
        List<String> name1 = List.of(nameOf.get(t));
        List<String> col1 = List.of(colorOf.get(t));
        double ap = ML.averagePrecision(yi, pp);
        ML.Roc r = ML.rocCurve(yi, pp);
        double auc = ML.auc(r.fpr, r.tpr);
        List<double[][]> rocOne = new ArrayList<>();
        rocOne.add(downsample(r.fpr, r.tpr));

        h.append("<div class=\"row\">");
        h.append("<div><div class=\"sub\" style=\"margin:6px 0\">PR-curve (AP = ").append(fmt3(ap)).append(")</div>")
                .append(curve("Recall", "Precision", one, name1, col1, false)).append("</div>");
        h.append("<div><div class=\"sub\" style=\"margin:6px 0\">ROC-curve (AUC = ").append(fmt3(auc)).append(")</div>")
                .append(curve("FPR", "TPR", rocOne, name1, col1, true)).append("</div>");
        h.append("</div>");

        // confusion + distribution + drift
        double thrv = thr.getOrDefault(t, 0.5);
        int tp = 0, fp = 0, fn = 0, tn = 0;
        List<Double> ph = new ArrayList<>(), be = new ArrayList<>();
        for (String[] row : rows) {
            boolean y = "1".equals(row[1]);
            double p = Double.parseDouble(row[2]);
            if (y) ph.add(p); else be.add(p);
            boolean pred = p >= thrv;
            if (y && pred) tp++; else if (!y && pred) fp++; else if (y) fn++; else tn++;
        }
        h.append("<div class=\"row\" style=\"margin-top:14px\">");
        h.append("<div><div class=\"sub\" style=\"margin:6px 0\">Confusion matrix (threshold = ").append(fmt3(thrv)).append(")</div>")
                .append(confusionHtml(tp, fp, fn, tn)).append("</div>");
        h.append("<div><div class=\"sub\" style=\"margin:6px 0\">Phan bo diem du doan</div>")
                .append(hist(ph, be, 440, 300)).append("</div>");
        h.append("</div>");

        double[] d = bucketPR(t);
        h.append("<div class=\"sub\" style=\"margin:14px 0 6px\">Drift PR-AUC theo thoi gian</div>")
                .append(driftChart(List.of(d), List.of(nameOf.get(t)), List.of(colorOf.get(t))));

        h.append("</div>");
        return h.toString();
    }

    // ---------- Du lieu ----------
    private double[][] yp(String t) {
        List<String[]> rows = preds.getOrDefault(t, new ArrayList<>());
        if (rows.isEmpty()) return null;
        int n = rows.size();
        double[] y = new double[n], p = new double[n];
        for (int i = 0; i < n; i++) { y[i] = Double.parseDouble(rows.get(i)[1]); p[i] = Double.parseDouble(rows.get(i)[2]); }
        return new double[][]{y, p};
    }

    private static int[] toInt(double[] a) {
        int[] o = new int[a.length];
        for (int i = 0; i < a.length; i++) o[i] = (int) a[i];
        return o;
    }

    private double[] bucketPR(String t) {
        List<String[]> rows = new ArrayList<>(preds.getOrDefault(t, new ArrayList<>()));
        double[] out = {0, 0, 0};
        if (rows.isEmpty()) return out;
        rows.sort(Comparator.comparing(a -> a[3]));
        int b = rows.size() / 3;
        for (int i = 0; i < 3; i++) {
            int lo = i * b, hi = i < 2 ? (i + 1) * b : rows.size();
            int n = hi - lo;
            int[] y = new int[n]; double[] p = new double[n];
            for (int k = 0; k < n; k++) { y[k] = Integer.parseInt(rows.get(lo + k)[1]); p[k] = Double.parseDouble(rows.get(lo + k)[2]); }
            out[i] = ML.averagePrecision(y, p);
        }
        return out;
    }

    private double[][] prPoints(double[] y, double[] p) {
        int n = y.length;
        Integer[] idx = new Integer[n];
        for (int i = 0; i < n; i++) idx[i] = i;
        Arrays.sort(idx, (a, b) -> Double.compare(p[b], p[a]));
        long P = 0;
        for (double yi : y) if (yi >= 0.5) P++;
        List<double[]> pts = new ArrayList<>();
        pts.add(new double[]{0, 1});
        long tp = 0, fp = 0;
        int k = Math.max(1, n / MAXPTS);
        for (int i = 0; i < n; i++) {
            if (y[idx[i]] >= 0.5) tp++; else fp++;
            if (i % k == 0 || i == n - 1) {
                double prec = tp / (double) Math.max(1, tp + fp);
                double rec = tp / (double) Math.max(1, P);
                pts.add(new double[]{rec, prec});
            }
        }
        return pts.toArray(new double[0][]);
    }

    private static double[][] downsample(double[] x, double[] y) {
        int n = x.length, k = Math.max(1, n / MAXPTS);
        List<double[]> pts = new ArrayList<>();
        for (int i = 0; i < n; i += k) pts.add(new double[]{x[i], y[i]});
        if ((n - 1) % k != 0) pts.add(new double[]{x[n - 1], y[n - 1]});
        return pts.toArray(new double[0][]);
    }

    private List<String[]> loadPreds(String tag) {
        for (String key : new String[]{"baseline", "variant", "advanced", "lexical"}) {
            File d = new File("runs", key);
            File m = new File(d, "metrics.json"), pf = new File(d, "test_predictions.csv");
            if (!m.isFile() || !pf.isFile()) continue;
            try {
                if (tag.equals(Evaluator.readFlatJson(m.getPath()).getOrDefault("model_tag", "?"))) return readRows(pf);
            } catch (Exception ignored) { }
        }
        File runsDir = new File("runs");
        if (runsDir.isDirectory()) {
            for (File d : runsDir.listFiles()) {
                File m = new File(d, "metrics.json"), pf = new File(d, "test_predictions.csv");
                if (!m.isFile() || !pf.isFile()) continue;
                try {
                    if (tag.equals(Evaluator.readFlatJson(m.getPath()).getOrDefault("model_tag", "?"))) return readRows(pf);
                } catch (Exception ignored) { }
            }
        }
        return new ArrayList<>();
    }

    private static List<String[]> readRows(File pf) {
        List<String[]> rows = new ArrayList<>();
        try (BufferedReader r = Csv.reader(pf.getPath())) {
            r.readLine();
            String line;
            while ((line = r.readLine()) != null) rows.add(Csv.parseLine(line).toArray(new String[0]));
        } catch (Exception e) {
            System.out.println("[warn] khong doc duoc " + pf + ": " + e.getMessage());
        }
        return rows;
    }

    private double thresholdOf(String tag) {
        for (String key : new String[]{"baseline", "variant", "advanced", "lexical"}) {
            File m = new File("runs", key + "/metrics.json");
            if (!m.isFile()) continue;
            try {
                Map<String, String> kv = Evaluator.readFlatJson(m.getPath());
                if (tag.equals(kv.getOrDefault("model_tag", "?")))
                    return Double.parseDouble(kv.getOrDefault("valid_threshold_at_1fpr", "0.5"));
            } catch (Exception ignored) { }
        }
        return 0.5;
    }

    private List<String> names() { List<String> s = new ArrayList<>(); for (String t : order) s.add(nameOf.get(t)); return s; }
    private List<String> colors() { List<String> s = new ArrayList<>(); for (String t : order) s.add(colorOf.get(t)); return s; }

    private static String card(String v, String label) {
        return "<div class=\"card\"><div class=\"v\">" + v + "</div><div class=\"l\">" + label + "</div></div>";
    }
    private static String fmt3(double v) { return String.format(Locale.US, "%.3f", v); }

    private static double avg(List<Map<String, String>> ds, String k) {
        if (ds == null || ds.isEmpty()) return 0;
        double s = 0;
        for (Map<String, String> d : ds) s += Double.parseDouble(d.getOrDefault(k, "0"));
        return s / ds.size();
    }

    private static String confusionHtml(int tp, int fp, int fn, int tn) {
        StringBuilder s = new StringBuilder();
        s.append("<table class=\"cm\"><thead><tr><th></th><th>Du doan: benign</th><th>Du doan: phish</th></tr></thead><tbody>");
        s.append("<tr><th>Thuc: benign</th><td class=\"tn\">TN = ").append(tn).append("</td><td class=\"fp\">FP = ").append(fp).append("</td></tr>");
        s.append("<tr><th>Thuc: phish</th><td class=\"fn\">FN = ").append(fn).append("</td><td class=\"tp\">TP = ").append(tp).append("</td></tr>");
        s.append("</tbody></table>");
        return s.toString();
    }

        // ---------- SVG helpers ----------

    private String curve(String xlab, String ylab, List<double[][]> curves, List<String> names, List<String> colors, boolean diagonal) {
        int width = 440, height = 300, ml = 46, mr = 14, mt = 20, mb = 42;
        int hh = height - mt - mb, w = width - ml - mr;
        StringBuilder s = new StringBuilder();
        s.append("<svg width=\"100%\" height=\"").append(height).append("\" viewBox=\"0 0 ").append(width).append(" ").append(height).append("\" font-family=\"sans-serif\">");
        for (int i = 0; i <= 5; i++) {
            double y = mt + hh - hh * i / 5.0;
            double x = ml + w * i / 5.0;
            s.append(String.format(Locale.US, "<line x1=\"%d\" y1=\"%.1f\" x2=\"%.1f\" y2=\"%.1f\" stroke=\"#eef1f5\"/>", ml, y, (double) (width - mr), y));
            s.append(String.format(Locale.US, "<line x1=\"%.1f\" y1=\"%d\" x2=\"%.1f\" y2=\"%d\" stroke=\"#eef1f5\"/>", x, mt, x, mt + hh));
            s.append(String.format(Locale.US, "<text x=\"%d\" y=\"%.1f\" text-anchor=\"end\" font-size=\"10\" fill=\"#8899a6\">%.1f</text>", ml - 6, y + 3, i / 5.0));
            s.append(String.format(Locale.US, "<text x=\"%.1f\" y=\"%d\" text-anchor=\"middle\" font-size=\"10\" fill=\"#8899a6\">%.1f</text>", x, mt + hh + 16, i / 5.0));
        }
        s.append(String.format(Locale.US, "<text x=\"%.1f\" y=\"%d\" text-anchor=\"middle\" font-size=\"11\" fill=\"#5a6b7b\">%s</text>", ml + w / 2.0, height - 6, xlab));
        s.append(String.format(Locale.US, "<text x=\"12\" y=\"%d\" font-size=\"11\" fill=\"#5a6b7b\" transform=\"rotate(-90 12 %d)\" text-anchor=\"middle\">%s</text>", mt + hh / 2, mt + hh / 2, ylab));
        if (diagonal)
            s.append(String.format(Locale.US, "<line x1=\"%d\" y1=\"%d\" x2=\"%.1f\" y2=\"%.1f\" stroke=\"#bdc3c7\" stroke-dasharray=\"4\"/>", ml, mt + hh, (double) (width - mr), (double) mt));
        for (int ci = 0; ci < curves.size(); ci++) {
            double[][] pts = curves.get(ci);
            if (pts == null || pts.length == 0) continue;
            StringBuilder poly = new StringBuilder();
            for (double[] pt : pts) {
                double x = ml + w * clamp(pt[0]);
                double y = mt + hh - hh * clamp(pt[1]);
                poly.append(String.format(Locale.US, "%.1f,%.1f ", x, y));
            }
            s.append("<polyline points=\"").append(poly.toString().trim()).append("\" fill=\"none\" stroke=\"").append(colors.get(ci)).append("\" stroke-width=\"2.2\"/>");
        }
        double lx = ml;
        for (int ci = 0; ci < curves.size(); ci++) {
            s.append(String.format(Locale.US, "<rect x=\"%.1f\" y=\"%d\" width=\"10\" height=\"10\" fill=\"%s\"/>", lx, mt + 4, colors.get(ci)));
            s.append(String.format(Locale.US, "<text x=\"%.1f\" y=\"%d\" font-size=\"10\" fill=\"#2c3e50\">%s</text>", lx + 14, mt + 13, shortName(names.get(ci))));
            lx += 16 + shortName(names.get(ci)).length() * 6.0;
        }
        s.append("</svg>");
        return s.toString();
    }

    private static double clamp(double v) { return Math.max(0, Math.min(1, v)); }

    private static String shortName(String n) {
        if (n.startsWith("Baseline")) return "Baseline";
        if (n.startsWith("Bien the")) return "Lexical";
        if (n.startsWith("Nang cao")) return "Ensemble";
        return n;
    }

    private static String splitDiagram() {
        int W = 900, H = 360, x0 = 120, x1 = 860, barH = 34;
        int y1 = 72, y2 = 224;
        double plotW = x1 - x0;
        StringBuilder s = new StringBuilder();
        s.append("<svg width=\"100%\" height=\"").append(H).append("\" viewBox=\"0 0 ").append(W).append(" ").append(H).append("\" font-family=\"sans-serif\">");

        // --- Row 1: random split ---
        s.append(String.format(Locale.US, "<text x=\"%d\" y=\"46\" font-size=\"14\" font-weight=\"bold\" fill=\"#c0392b\">Split RANDOM &rarr; LEAKAGE</text>", x0));
        s.append(String.format(Locale.US, "<text x=\"%d\" y=\"64\" font-size=\"11\" fill=\"#5a6b7b\">mau train/test tron lan, khong theo thoi gian</text>", x0));
        int stripe = 18;
        int n = (int) (plotW / stripe);
        int iTest = -1, iTrain = -1;
        for (int i = 0; i < n; i++) {
            boolean isTest = ((i * 13) % 17) < 6;
            if (isTest && iTest < 0) iTest = i;
            if (!isTest && iTrain < 0 && i > 3) iTrain = i;
            String fill = isTest ? "#f5b7b1" : "#aed6f1";
            s.append(String.format(Locale.US, "<rect x=\"%.1f\" y=\"%d\" width=\"%d\" height=\"%d\" fill=\"%s\"/>",
                    (double) (x0 + i * stripe), y1, stripe - 1, barH, fill));
        }
        double cy1 = y1 + barH / 2.0;
        double cxT = x0 + iTest * stripe + stripe / 2.0;
        double cxN = x0 + iTrain * stripe + stripe / 2.0;
        s.append(String.format(Locale.US, "<line x1=\"%.1f\" y1=\"%.1f\" x2=\"%.1f\" y2=\"%.1f\" stroke=\"#c0392b\" stroke-width=\"2\" stroke-dasharray=\"5\"/>", cxN, cy1, cxT, cy1));
        s.append(String.format(Locale.US, "<circle cx=\"%.1f\" cy=\"%.1f\" r=\"10\" fill=\"#c0392b\"/><text x=\"%.1f\" y=\"%.1f\" text-anchor=\"middle\" font-size=\"11\" font-weight=\"bold\" fill=\"#fff\">A</text>", cxN, cy1, cxN, cy1 + 4));
        s.append(String.format(Locale.US, "<circle cx=\"%.1f\" cy=\"%.1f\" r=\"10\" fill=\"#c0392b\"/><text x=\"%.1f\" y=\"%.1f\" text-anchor=\"middle\" font-size=\"11\" font-weight=\"bold\" fill=\"#fff\">A</text>", cxT, cy1, cxT, cy1 + 4));
        s.append(String.format(Locale.US, "<text x=\"%.1f\" y=\"%d\" text-anchor=\"middle\" font-size=\"12\" font-weight=\"bold\" fill=\"#c0392b\">domain A o CA train va test</text>",
                (cxN + cxT) / 2.0, y1 + barH + 22));
        // legend row1
        s.append(legend(x1 - 150, 52, "#aed6f1", "#f5b7b1"));

        // --- Row 2: temporal group split ---
        s.append(String.format(Locale.US, "<text x=\"%d\" y=\"188\" font-size=\"14\" font-weight=\"bold\" fill=\"#1e8449\">Split TEMPORAL + GROUP (do an) &rarr; overlap = 0%%</text>", x0));
        s.append(String.format(Locale.US, "<text x=\"%d\" y=\"206\" font-size=\"11\" fill=\"#5a6b7b\">train cu &lt; valid &lt; test moi; moi domain chi thuoc mot tap</text>", x0));
        int wTrain = (int) (plotW * 0.70), wValid = (int) (plotW * 0.15);
        int wTest = (int) plotW - wTrain - wValid;
        String[] lab = {"TRAIN (cu)", "VALID", "TEST (moi)"};
        int[] ww = {wTrain, wValid, wTest};
        String[] fc = {"#2980b9", "#f39c12", "#e74c3c"};
        int x = x0;
        for (int i = 0; i < 3; i++) {
            s.append(String.format(Locale.US, "<rect x=\"%d\" y=\"%d\" width=\"%d\" height=\"%d\" fill=\"%s\"/>", x, y2, ww[i] - 2, barH, fc[i]));
            s.append(String.format(Locale.US, "<text x=\"%.1f\" y=\"%d\" text-anchor=\"middle\" font-size=\"11\" font-weight=\"bold\" fill=\"#fff\">%s</text>",
                    x + ww[i] / 2.0, y2 + barH / 2 + 4, lab[i]));
            x += ww[i];
        }
        // timeline arrow
        int ay = y2 + barH + 26;
        s.append(String.format(Locale.US, "<line x1=\"%d\" y1=\"%d\" x2=\"%d\" y2=\"%d\" stroke=\"#5a6b7b\" stroke-width=\"1.5\"/>", x0, ay, x1, ay));
        s.append(String.format(Locale.US, "<polygon points=\"%d,%d %d,%d %d,%d\" fill=\"#5a6b7b\"/>", x1, ay, x1 - 8, ay - 4, x1 - 8, ay + 4));
        s.append(String.format(Locale.US, "<text x=\"%d\" y=\"%d\" text-anchor=\"end\" font-size=\"11\" fill=\"#5a6b7b\">thoi gian &rarr;</text>", x1, ay + 18));
        s.append(String.format(Locale.US, "<text x=\"%d\" y=\"%d\" font-size=\"11\" fill=\"#5a6b7b\">samples: train 72.060 | valid 15.233 | test 14.263</text>", x0, ay + 18));

        s.append("</svg>");
        return s.toString();
    }

    private static String legend(int x, int y, String c1, String c2) {
        StringBuilder s = new StringBuilder();
        s.append(String.format(Locale.US, "<rect x=\"%d\" y=\"%d\" width=\"12\" height=\"12\" fill=\"%s\"/><text x=\"%d\" y=\"%d\" font-size=\"11\" fill=\"#2c3e50\">train</text>", x, y, c1, x + 16, y + 10));
        s.append(String.format(Locale.US, "<rect x=\"%d\" y=\"%d\" width=\"12\" height=\"12\" fill=\"%s\"/><text x=\"%d\" y=\"%d\" font-size=\"11\" fill=\"#2c3e50\">test</text>", x + 70, y, c2, x + 86, y + 10));
        return s.toString();
    }

    private static String pipelineDiagram() {
        int W = 900, H = 330;
        StringBuilder s = new StringBuilder();
        s.append("<svg width=\"100%\" height=\"").append(H).append("\" viewBox=\"0 0 ").append(W).append(" ").append(H).append("\" font-family=\"sans-serif\">");
        s.append("<defs><marker id=\"ar\" markerWidth=\"8\" markerHeight=\"8\" refX=\"7\" refY=\"3\" orient=\"auto\">")
                .append("<path d=\"M0,0 L7,3 L0,6 Z\" fill=\"#5a6b7b\"/></marker></defs>");

        // --- Pipeline tong ---
        s.append(String.format(Locale.US, "<text x=\"30\" y=\"30\" font-size=\"13\" font-weight=\"bold\" fill=\"#2c3e50\">Pipeline tong: Data &rarr; Split &rarr; Feature &rarr; Model &rarr; Metric</text>"));
        String[] steps = {"URL", "Dedup +\nchuan hoa", "Temporal +\ngroup split", "Features\nlexical + TF-IDF", "Model\nLR / ensemble", "Metric\nPR-AUC, R@1%FPR"};
        int bw = 125, gap = 18, bx = 30, by = 46, bh = 50;
        for (int i = 0; i < steps.length; i++) {
            int x = bx + i * (bw + gap);
            s.append(box(x, by, bw, bh, steps[i], "#eaf2f8", "#2980b9"));
            if (i < steps.length - 1)
                s.append(String.format(Locale.US, "<line x1=\"%d\" y1=\"%d\" x2=\"%d\" y2=\"%d\" stroke=\"#5a6b7b\" stroke-width=\"1.5\" marker-end=\"url(#ar)\"/>",
                        x + bw + 1, by + bh / 2, x + bw + gap - 3, by + bh / 2));
        }

        // --- Ensemble ---
        s.append(String.format(Locale.US, "<text x=\"30\" y=\"135\" font-size=\"13\" font-weight=\"bold\" fill=\"#2c3e50\">Model nang cao: Ensemble 2 nhanh LR (trung binh xac suat)</text>"));
        int ux = 160, uw = 180, uh = 46;
        int mx = 380, mw = 110;
        s.append(box(30, 190, 80, 44, "URL", "#eaf2f8", "#2980b9"));
        s.append(box(ux, 160, uw, uh, "20 lexical\nfeatures", "#eaf2f8", "#2980b9"));
        s.append(box(ux, 250, uw, uh, "char n-gram\nTF-IDF (2..4)", "#eaf2f8", "#2980b9"));
        s.append(box(mx, 160, mw, uh, "Lexical LR", "#d5f5e3", "#1e8449"));
        s.append(box(mx, 250, mw, uh, "TF-IDF LR", "#d5f5e3", "#1e8449"));
        s.append(box(530, 196, 180, 52, "p = 0.4*p_lex\n+ 0.6*p_tfidf", "#fdebd0", "#e67e22"));
        s.append(box(740, 196, 140, 52, "threshold FPR~1%\n-> metrics", "#eaf2f8", "#2980b9"));

        s.append(elbow(110, 202, 135, 183, 160));
        s.append(elbow(110, 222, 135, 273, 160));
        s.append(String.format(Locale.US, "<line x1=\"%d\" y1=\"183\" x2=\"%d\" y2=\"183\" stroke=\"#5a6b7b\" stroke-width=\"1.5\" marker-end=\"url(#ar)\"/>", ux + uw + 1, mx - 3));
        s.append(String.format(Locale.US, "<line x1=\"%d\" y1=\"273\" x2=\"%d\" y2=\"273\" stroke=\"#5a6b7b\" stroke-width=\"1.5\" marker-end=\"url(#ar)\"/>", ux + uw + 1, mx - 3));
        s.append(elbow(mx + mw, 183, 510, 214, 530));
        s.append(elbow(mx + mw, 273, 510, 230, 530));
        s.append(String.format(Locale.US, "<line x1=\"710\" y1=\"222\" x2=\"737\" y2=\"222\" stroke=\"#5a6b7b\" stroke-width=\"1.5\" marker-end=\"url(#ar)\"/>"));
        s.append("</svg>");
        return s.toString();
    }

    private static String box(int x, int y, int w, int h, String text, String fill, String stroke) {
        StringBuilder s = new StringBuilder();
        s.append(String.format(Locale.US, "<rect x=\"%d\" y=\"%d\" width=\"%d\" height=\"%d\" rx=\"7\" fill=\"%s\" stroke=\"%s\" stroke-width=\"1.4\"/>", x, y, w, h, fill, stroke));
        String[] lines = text.split("\n");
        double cy = y + h / 2.0 - (lines.length - 1) * 7.0 + 4;
        for (int i = 0; i < lines.length; i++)
            s.append(String.format(Locale.US, "<text x=\"%.1f\" y=\"%.1f\" text-anchor=\"middle\" font-size=\"11\" fill=\"#1f2d3d\">%s</text>", x + w / 2.0, cy + i * 14.0, lines[i]));
        return s.toString();
    }

    private static String elbow(int x1, int y1, int midx, int y2, int x2) {
        return String.format(Locale.US, "<path d=\"M%d %d L%d %d L%d %d L%d %d\" fill=\"none\" stroke=\"#5a6b7b\" stroke-width=\"1.5\" marker-end=\"url(#ar)\"/>",
                x1, y1, midx, y1, midx, y2, x2 - 3, y2);
    }

    private static String barMulti(String[] labels, List<String> names, List<String> colors, double[][] values) {
        int width = 900, height = 360, ml = 50, mr = 20, mb = 70, mt = 44;
        int n = labels.length, ns = names.size();
        double plotW = width - ml - mr, plotH = height - mt - mb;
        int h = (int) plotH;
        double vmax = 0;
        for (double[] v : values) for (double x : v) vmax = Math.max(vmax, x);
        vmax = Math.min(1.0, (Math.floor(vmax * 10) + 1) / 10.0);
        double cw = plotW / n, bw = cw / (ns + 1);
        StringBuilder s = new StringBuilder();
        s.append("<svg width=\"100%\" height=\"").append(height).append("\" viewBox=\"0 0 ").append(width).append(" ").append(height).append("\" font-family=\"sans-serif\">");
        for (int i = 0; i <= 10; i++) {
            double y = mt + h - h * i / 10.0;
            s.append(String.format(Locale.US, "<line x1=\"%d\" y1=\"%.1f\" x2=\"%.1f\" y2=\"%.1f\" stroke=\"#eef1f5\"/>", ml, y, (double) (width - mr), y));
            s.append(String.format(Locale.US, "<text x=\"%d\" y=\"%.1f\" text-anchor=\"end\" font-size=\"11\" fill=\"#8899a6\">%.1f</text>", ml - 8, y + 4, i / 10.0));
        }
        for (int gi = 0; gi < n; gi++) {
            for (int si = 0; si < ns; si++) {
                double x = ml + gi * cw + (si + 1) * bw - bw / 2;
                double val = values[si][gi];
                double bh = h * val / vmax, y = mt + h - bh;
                s.append(String.format(Locale.US, "<rect x=\"%.1f\" y=\"%.1f\" width=\"%.1f\" height=\"%.1f\" rx=\"2\" fill=\"%s\"/>", x, y, bw * 0.86, bh, colors.get(si)));
                s.append(String.format(Locale.US, "<text x=\"%.1f\" y=\"%.1f\" text-anchor=\"middle\" font-size=\"10\" fill=\"#2c3e50\">%.3f</text>", x + bw * 0.43, y - 5, val));
            }
            s.append(String.format(Locale.US, "<text x=\"%.1f\" y=\"%d\" text-anchor=\"middle\" font-size=\"13\" fill=\"#2c3e50\">%s</text>", ml + gi * cw + cw / 2, height - 40, labels[gi]));
        }
        double lx = ml;
        for (int si = 0; si < ns; si++) {
            s.append(String.format(Locale.US, "<rect x=\"%.1f\" y=\"%d\" width=\"13\" height=\"13\" rx=\"2\" fill=\"%s\"/>", lx, height - 22, colors.get(si)));
            s.append(String.format(Locale.US, "<text x=\"%.1f\" y=\"%d\" font-size=\"12\" fill=\"#2c3e50\">%s</text>", lx + 18, height - 11, shortName(names.get(si))));
            lx += 30 + shortName(names.get(si)).length() * 7.2;
        }
        s.append("</svg>");
        return s.toString();
    }

    private static String driftChart(List<double[]> series, List<String> names, List<String> colors) {
        int width = 900, height = 330, ml = 50, mr = 20, mb = 56, mt = 30;
        int h = height - mt - mb, w = width - ml - mr;
        double lo = Double.MAX_VALUE, hi = -Double.MAX_VALUE;
        for (double[] v : series) for (double x : v) { lo = Math.min(lo, x); hi = Math.max(hi, x); }
        double pad = Math.max(0.02, (hi - lo) * 0.3);
        lo = Math.max(0, lo - pad); hi = Math.min(1.0, hi + pad);
        if (hi - lo < 1e-6) hi = lo + 0.1;
        String[] bnames = {"Cu (07-08/2026)", "Giua (08-09/2026)", "Moi (09-10/2026)"};
        StringBuilder s = new StringBuilder();
        s.append("<svg width=\"100%\" height=\"").append(height).append("\" viewBox=\"0 0 ").append(width).append(" ").append(height).append("\" font-family=\"sans-serif\">");
        for (int i = 0; i <= 5; i++) {
            double v = lo + (hi - lo) * i / 5.0;
            double y = mt + h - h * (v - lo) / (hi - lo);
            s.append(String.format(Locale.US, "<line x1=\"%d\" y1=\"%.1f\" x2=\"%.1f\" y2=\"%.1f\" stroke=\"#eef1f5\"/>", ml, y, (double) (width - mr), y));
            s.append(String.format(Locale.US, "<text x=\"%d\" y=\"%.1f\" text-anchor=\"end\" font-size=\"11\" fill=\"#8899a6\">%.2f</text>", ml - 8, y + 4, v));
        }
        for (int si = 0; si < series.size(); si++) {
            double[] vals = series.get(si);
            StringBuilder poly = new StringBuilder();
            for (int i = 0; i < vals.length; i++) {
                double x = ml + w * i / (double) Math.max(1, vals.length - 1);
                double y = mt + h - h * (vals[i] - lo) / (hi - lo);
                poly.append(String.format(Locale.US, "%.1f,%.1f ", x, y));
            }
            s.append("<polyline points=\"").append(poly.toString().trim()).append("\" fill=\"none\" stroke=\"").append(colors.get(si)).append("\" stroke-width=\"2.4\"/>");
            for (int i = 0; i < vals.length; i++) {
                double x = ml + w * i / (double) Math.max(1, vals.length - 1);
                double y = mt + h - h * (vals[i] - lo) / (hi - lo);
                s.append(String.format(Locale.US, "<circle cx=\"%.1f\" cy=\"%.1f\" r=\"4\" fill=\"%s\"/>", x, y, colors.get(si)));
                if (series.size() == 1)
                    s.append(String.format(Locale.US, "<text x=\"%.1f\" y=\"%.1f\" text-anchor=\"middle\" font-size=\"11\" font-weight=\"bold\" fill=\"#2c3e50\">%.3f</text>", x, y - 10, vals[i]));
            }
        }
        for (int i = 0; i < 3; i++) {
            double x = ml + w * i / 2.0;
            s.append(String.format(Locale.US, "<text x=\"%.1f\" y=\"%d\" text-anchor=\"middle\" font-size=\"12\" fill=\"#2c3e50\">%s</text>", x, height - 18, bnames[i]));
        }
        double lx = ml;
        for (int si = 0; si < series.size(); si++) {
            s.append(String.format(Locale.US, "<rect x=\"%.1f\" y=\"%d\" width=\"13\" height=\"13\" fill=\"%s\"/>", lx, height - 22, colors.get(si)));
            s.append(String.format(Locale.US, "<text x=\"%.1f\" y=\"%d\" font-size=\"12\" fill=\"#2c3e50\">%s</text>", lx + 18, height - 11, shortName(names.get(si))));
            lx += 30 + shortName(names.get(si)).length() * 7.2;
        }
        s.append("</svg>");
        return s.toString();
    }

    private static String hist(List<Double> ph, List<Double> be, int width, int height) {
        int ml = 46, mr = 14, mb = 40, mt = 20, nbins = 20;
        int h = height - mt - mb, w = width - ml - mr;
        int[] bp = new int[nbins], bb = new int[nbins];
        for (double v : ph) bp[Math.min(nbins - 1, (int) (v * nbins))]++;
        for (double v : be) bb[Math.min(nbins - 1, (int) (v * nbins))]++;
        int mx = 1;
        for (int i = 0; i < nbins; i++) mx = Math.max(mx, Math.max(bp[i], bb[i]));
        double bw = w / (double) nbins;
        StringBuilder s = new StringBuilder();
        s.append("<svg width=\"100%\" height=\"").append(height).append("\" viewBox=\"0 0 ").append(width).append(" ").append(height).append("\" font-family=\"sans-serif\">");
        for (int i = 0; i < nbins; i++) {
            double x = ml + i * bw + 1;
            double hp = h * bp[i] / (double) mx, hb = h * bb[i] / (double) mx;
            s.append(String.format(Locale.US, "<rect x=\"%.1f\" y=\"%.1f\" width=\"%.1f\" height=\"%.1f\" fill=\"#e74c3c\" opacity=\"0.8\"/>", x, mt + h - hp, bw / 2 - 1.5, hp));
            s.append(String.format(Locale.US, "<rect x=\"%.1f\" y=\"%.1f\" width=\"%.1f\" height=\"%.1f\" fill=\"#2ecc71\" opacity=\"0.8\"/>", x + bw / 2, mt + h - hb, bw / 2 - 1.5, hb));
            if (i % 5 == 0)
                s.append(String.format(Locale.US, "<text x=\"%.1f\" y=\"%d\" font-size=\"10\" fill=\"#8899a6\">%.1f</text>", x, height - 12, i / (double) nbins));
        }
        double lx = ml;
        s.append(String.format(Locale.US, "<rect x=\"%.1f\" y=\"%d\" width=\"12\" height=\"12\" fill=\"#e74c3c\"/>", lx, height - 14));
        s.append(String.format(Locale.US, "<text x=\"%.1f\" y=\"%d\" font-size=\"11\" fill=\"#2c3e50\">Phish</text>", lx + 16, height - 4));
        lx += 70;
        s.append(String.format(Locale.US, "<rect x=\"%.1f\" y=\"%d\" width=\"12\" height=\"12\" fill=\"#2ecc71\"/>", lx, height - 14));
        s.append(String.format(Locale.US, "<text x=\"%.1f\" y=\"%d\" font-size=\"11\" fill=\"#2c3e50\">Benign</text>", lx + 16, height - 4));
        s.append("</svg>");
        return s.toString();
    }
}
