package phishing;

/** Gom tat ca runs metrics.json -> bang + drift theo 3 bucket thoi gian. */
import java.io.*;
import java.util.*;

public final class Evaluator {

    public void run() throws Exception {
        List<String> files = new ArrayList<>();
        File runs = new File("runs");
        if (runs.isDirectory()) {
            for (File d : runs.listFiles()) {
                File m = new File(d, "metrics.json");
                if (m.isFile()) files.add(m.getPath());
            }
        }
        Collections.sort(files);
        if (files.isEmpty()) {
            System.out.println("Chua co runs. Chay: java ... -m train configs/baseline.properties");
            return;
        }

        System.out.printf("%-45s %8s %8s %8s%n", "run", "PR-AUC", "ROC-AUC", "R@1%FPR");
        Map<String, List<double[]>> groups = new LinkedHashMap<>();
        Map<String, String> tags = new LinkedHashMap<>();
        for (String f : files) {
            Map<String, String> kv = readFlatJson(f);
            double pra = d(kv.get("pr_auc")), roc = d(kv.get("roc_auc")), r1 = d(kv.get("r_at_1fpr"));
            System.out.printf("%-45s %8.4f %8.4f %8.4f%n", f, pra, roc, r1);
            String tag = kv.getOrDefault("model_tag", "?");
            groups.computeIfAbsent(tag, k -> new ArrayList<>()).add(new double[]{pra, r1});
            tags.put(f, tag);
        }
        for (Map.Entry<String, List<double[]>> e : groups.entrySet()) {
            List<double[]> ds = e.getValue();
            double[] pa = new double[ds.size()], ra = new double[ds.size()];
            for (int i = 0; i < ds.size(); i++) { pa[i] = ds.get(i)[0]; ra[i] = ds.get(i)[1]; }
            System.out.printf("[%s] n=%d PR-AUC=%.4f+/-%.4f R@1%%FPR=%.4f+/-%.4f%n",
                    e.getKey(), ds.size(), mean(pa), std(pa), mean(ra), std(ra));
        }

        // Drift tren model tot nhat (uu tien advanced > lexical/variant > dau tien)
        String predFile = null;
        for (String key : new String[]{"advanced", "lexical", "variant"}) {
            for (String f : files) {
                if (f.contains(key)) {
                    File pf = new File(new File(f).getParent(), "test_predictions.csv");
                    if (pf.exists()) { predFile = pf.getPath(); break; }
                }
            }
            if (predFile != null) break;
        }
        if (predFile == null) {
            File pf = new File(new File(files.get(0)).getParent(), "test_predictions.csv");
            if (pf.exists()) predFile = pf.getPath();
        }
        if (predFile != null) drift(predFile);
    }

    private void drift(String path) throws Exception {
        List<String[]> rows = new ArrayList<>();
        try (BufferedReader r = Csv.reader(path)) {
            r.readLine();
            String line;
            while ((line = r.readLine()) != null) rows.add(Csv.parseLine(line).toArray(new String[0]));
        }
        rows.sort(Comparator.comparing(a -> a[3]));
        int b = rows.size() / 3;
        String[] names = {"cu", "giua", "moi"};
        for (int i = 0; i < 3; i++) {
            int lo = i * b, hi = i < 2 ? (i + 1) * b : rows.size();
            int n = hi - lo;
            int[] y = new int[n];
            double[] p = new double[n];
            for (int k = 0; k < n; k++) {
                y[k] = Integer.parseInt(rows.get(lo + k)[1]);
                p[k] = Double.parseDouble(rows.get(lo + k)[2]);
            }
            double pos = 0;
            for (int yi : y) pos += yi;
            System.out.printf("[drift:%s] n=%d pos_rate=%.3f PR-AUC~%.4f time %s -> %s%n",
                    names[i], n, pos / n, ML.averagePrecision(y, p),
                    rows.get(lo)[3], rows.get(hi - 1)[3]);
        }
    }

    static Map<String, String> readFlatJson(String path) throws IOException {
        String s = new String(java.nio.file.Files.readAllBytes(new File(path).toPath()), "UTF-8");
        Map<String, String> kv = new LinkedHashMap<>();
        java.util.regex.Matcher m = java.util.regex.Pattern
                .compile("\"([^\"]+)\"\\s*:\\s*(\"([^\"]*)\"|[^,}\\s]+)").matcher(s);
        while (m.find()) {
            kv.put(m.group(1), m.group(3) != null ? m.group(3) : m.group(2));
        }
        return kv;
    }

    private static double d(String s) { return s == null ? 0 : Double.parseDouble(s); }

    static double mean(double[] a) {
        double s = 0;
        for (double v : a) s += v;
        return s / a.length;
    }

    static double std(double[] a) {
        if (a.length < 2) return 0;
        double m = mean(a), s = 0;
        for (double v : a) s += (v - m) * (v - m);
        return Math.sqrt(s / (a.length - 1));
    }
}
