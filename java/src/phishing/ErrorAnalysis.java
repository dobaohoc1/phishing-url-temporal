package phishing;

/** Phan tich loi FP/FN tren run lexical. */
import java.io.*;
import java.util.*;

public final class ErrorAnalysis {

    public void run(String runDir, int topk) throws Exception {
        File dir = new File(runDir);
        Map<String, String> kv = Evaluator.readFlatJson(new File(dir, "metrics.json").getPath());
        double thr = Double.parseDouble(kv.getOrDefault("valid_threshold_at_1fpr", "0.5"));

        List<String[]> fp = new ArrayList<>(), fn = new ArrayList<>();
        int total = 0;
        try (BufferedReader r = Csv.reader(new File(dir, "test_predictions.csv").getPath())) {
            r.readLine();
            String line;
            while ((line = r.readLine()) != null) {
                String[] c = Csv.parseLine(line).toArray(new String[0]);
                double prob = Double.parseDouble(c[2]);
                int label = Integer.parseInt(c[1]);
                total++;
                if (label == 0 && prob >= thr) fp.add(c);
                else if (label == 1 && prob < thr) fn.add(c);
            }
        }
        fp.sort((a, b) -> Double.compare(Double.parseDouble(b[2]), Double.parseDouble(a[2])));
        fn.sort((a, b) -> Double.compare(Double.parseDouble(a[2]), Double.parseDouble(b[2])));

        System.out.printf("test=%d FP=%d FN=%d threshold=%s%n", total, fp.size(), fn.size(),
                String.format(Locale.US, "%.4f", thr));
        System.out.println("--- TOP " + topk + " FP (benign bi cham nham) ---");
        for (int i = 0; i < Math.min(topk, fp.size()); i++)
            System.out.printf("  %.3f %s%n", Double.parseDouble(fp.get(i)[2]), cut(fp.get(i)[0], 90));
        System.out.println("--- TOP " + topk + " FN (phish bi bo sot) ---");
        for (int i = 0; i < Math.min(topk, fn.size()); i++)
            System.out.printf("  %.3f %s%n", Double.parseDouble(fn.get(i)[2]), cut(fn.get(i)[0], 90));

        new File("reports").mkdirs();
        try (Writer w = new OutputStreamWriter(new FileOutputStream("reports/error_analysis.md"), "UTF-8")) {
            w.write("# Phan tich loi (" + runDir + ", threshold=" + thr + ")\n\n");
            w.write("Test: " + total + " mau | FP=" + fp.size() + " | FN=" + fn.size() + "\n\n");
            w.write("## False Positive (benign -> phish)\n\n");
            w.write("Nhan xet: chu yeu la domain ha tang hop le nhung nhin giong DGA "
                    + "(VD: awsdns-*.co.uk, punycode xn--...) -> can allowlist ha tang / tuoi domain.\n\n");
            for (int i = 0; i < Math.min(topk, fp.size()); i++)
                w.write("- prob=" + String.format(Locale.US, "%.3f", Double.parseDouble(fp.get(i)[2]))
                        + " `" + cut(fp.get(i)[0], 100) + "`\n");
            w.write("\n## False Negative (phish -> benign)\n\n");
            w.write("Nhan xet: hai nhom — (a) URL ngan, sach tren TLD re (.top/.icu/.sbs); "
                    + "(b) host dai lam diem xuong. Trong so hoc duoc cho brand_cnt ~ 0 va thieu uy tin TLD.\n\n");
            for (int i = 0; i < Math.min(topk, fn.size()); i++)
                w.write("- prob=" + String.format(Locale.US, "%.3f", Double.parseDouble(fn.get(i)[2]))
                        + " `" + cut(fn.get(i)[0], 100) + "`\n");
        }
        System.out.println("[ok] -> reports/error_analysis.md");
    }

    private static String cut(String s, int n) {
        return s.length() <= n ? s : s.substring(0, n);
    }
}
