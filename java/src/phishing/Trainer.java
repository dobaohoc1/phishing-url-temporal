package phishing;

/** Train baseline (rule-based) hoac bien the (lexical + logistic regression). */
import java.io.*;
import java.util.*;

public final class Trainer {

    public static class Metrics {
        public String modelTag, config;
        public int seed;
        public double prAuc, rocAuc, rAt1fpr, threshold, precision, recall, f1;
        public int nTrain, nValid, nTest, nDedupRemoved;

        public String toJson() {
            StringBuilder sb = new StringBuilder();
            sb.append("{\n");
            sb.append("  \"model_tag\": \"").append(modelTag).append("\",\n");
            sb.append("  \"config\": \"").append(config).append("\",\n");
            sb.append("  \"seed\": ").append(seed).append(",\n");
            sb.append("  \"pr_auc\": ").append(round(prAuc)).append(",\n");
            sb.append("  \"roc_auc\": ").append(round(rocAuc)).append(",\n");
            sb.append("  \"r_at_1fpr\": ").append(round(rAt1fpr)).append(",\n");
            sb.append("  \"valid_threshold_at_1fpr\": ").append(round(threshold)).append(",\n");
            sb.append("  \"precision\": ").append(round(precision)).append(",\n");
            sb.append("  \"recall\": ").append(round(recall)).append(",\n");
            sb.append("  \"f1\": ").append(round(f1)).append(",\n");
            sb.append("  \"n_train\": ").append(nTrain).append(",\n");
            sb.append("  \"n_valid\": ").append(nValid).append(",\n");
            sb.append("  \"n_test\": ").append(nTest).append(",\n");
            sb.append("  \"n_dedup_removed\": ").append(nDedupRemoved).append("\n");
            sb.append("}\n");
            return sb.toString();
        }
    }

    public static Metrics run(String configPath, Integer seedOverride, String outputOverride) throws Exception {
        Properties cfg = new Properties();
        try (InputStream in = new FileInputStream(configPath)) { cfg.load(in); }

        int seed = seedOverride != null ? seedOverride : Integer.parseInt(cfg.getProperty("seed", "42"));
        String dataPath = cfg.getProperty("data", "data/processed/dataset.csv");
        if (!new File(dataPath).exists()) dataPath = "data/processed/dataset.csv";
        String model = cfg.getProperty("model", "baseline");
        double r1 = Double.parseDouble(cfg.getProperty("ratio1", "0.7"));
        double r2 = Double.parseDouble(cfg.getProperty("ratio2", "0.15"));
        String outDir = outputOverride != null ? outputOverride : cfg.getProperty("output", "runs/exp");

        System.out.println("[*] Dang load va dedup " + dataPath + " ...");
        List<Sample> rows = DataLoader.load(dataPath);
        DataLoader.DedupResult dr = DataLoader.dedup(rows);
        System.out.printf("[dedup] da loai %d URLs trung, con lai %d URLs%n", dr.removed, dr.rows.size());

        TemporalSplit.SplitResult sp = TemporalSplit.split(dr.rows, r1, r2);
        int[] yte = labels(sp.test);
        int[] yva = labels(sp.valid);

        double[] pv, pt;
        String tag;
        ML.Model modelObj = null;
        double[] mu = null, sd = null;

        if (model.equals("tfidf") || model.equals("advanced")) {
            System.out.println("[*] Trich xuat char n-gram TF-IDF + 20 lexical...");
            double[][] XtrL = LexicalFeatures.extract(sp.train);
            double[][] XvaL = LexicalFeatures.extract(sp.valid);
            double[][] XteL = LexicalFeatures.extract(sp.test);
            double[][] ms = ML.standardizeFit(XtrL);
            mu = ms[0]; sd = ms[1];
            TfidfFeatures.Vocab vocab = TfidfFeatures.fit(sp.train);
            int tEpochs = Integer.parseInt(cfg.getProperty("tfidf_epochs", "80"));
            double tLr = Double.parseDouble(cfg.getProperty("tfidf_lr", "0.5"));
            double tLex = Double.parseDouble(cfg.getProperty("tfidf_lexweight", "1.0"));
            TfidfFeatures.CSR tr = TfidfFeatures.transform(sp.train, vocab, ML.standardizeApply(XtrL, mu, sd), tLex);
            TfidfFeatures.CSR va = TfidfFeatures.transform(sp.valid, vocab, ML.standardizeApply(XvaL, mu, sd), tLex);
            TfidfFeatures.CSR te = TfidfFeatures.transform(sp.test, vocab, ML.standardizeApply(XteL, mu, sd), tLex);
            int[] ytr = labels(sp.train);
            System.out.printf("[*] Huan luyen TF-IDF LR (dim=%d) tren %d mau...%n", tr.dim, sp.train.size());
            modelObj = ML.trainSparse(tr.idx, tr.val, tr.dim, ytr, tLr, tEpochs, 1e-4, true, seed);
            pv = ML.predictSparse(va.idx, va.val, modelObj);
            pt = ML.predictSparse(te.idx, te.val, modelObj);
            tag = "tfidf_char_logistic_regression";
        } else if (model.equals("ensemble")) {
            System.out.println("[*] Ensemble: lexical LR + char n-gram TF-IDF LR...");
            double[][] XtrL = LexicalFeatures.extract(sp.train);
            double[][] XvaL = LexicalFeatures.extract(sp.valid);
            double[][] XteL = LexicalFeatures.extract(sp.test);
            double[][] ms = ML.standardizeFit(XtrL);
            mu = ms[0]; sd = ms[1];
            int[] ytr = labels(sp.train);
            ML.Model lex = ML.trainLR(ML.standardizeApply(XtrL, mu, sd), ytr, 0.5, 1000, 1e-4, true, seed);
            double[] pvL = ML.predictProba(ML.standardizeApply(XvaL, mu, sd), lex);
            double[] ptL = ML.predictProba(ML.standardizeApply(XteL, mu, sd), lex);
            TfidfFeatures.Vocab vocab = TfidfFeatures.fit(sp.train);
            int tEpochs = Integer.parseInt(cfg.getProperty("tfidf_epochs", "200"));
            double tLr = Double.parseDouble(cfg.getProperty("tfidf_lr", "2.0"));
            TfidfFeatures.CSR tr = TfidfFeatures.transform(sp.train, vocab, ML.standardizeApply(XtrL, mu, sd), 1.0);
            TfidfFeatures.CSR va = TfidfFeatures.transform(sp.valid, vocab, ML.standardizeApply(XvaL, mu, sd), 1.0);
            TfidfFeatures.CSR te = TfidfFeatures.transform(sp.test, vocab, ML.standardizeApply(XteL, mu, sd), 1.0);
            modelObj = ML.trainSparse(tr.idx, tr.val, tr.dim, ytr, tLr, tEpochs, 1e-4, true, seed);
            double[] pvT = ML.predictSparse(va.idx, va.val, modelObj);
            double[] ptT = ML.predictSparse(te.idx, te.val, modelObj);
            double bw = Double.parseDouble(cfg.getProperty("blend", "0.5"));
            pv = blend(pvL, pvT, bw);
            pt = blend(ptL, ptT, bw);
            tag = "ensemble_lexical_tfidf";
        } else if (model.equals("lexical") || model.equals("logistic") || model.equals("lightgbm")) {
            System.out.println("[*] Trich xuat 20 dac trung lexical...");
            double[][] Xtr = LexicalFeatures.extract(sp.train);
            double[][] Xva = LexicalFeatures.extract(sp.valid);
            double[][] Xte = LexicalFeatures.extract(sp.test);
            double[][] ms = ML.standardizeFit(Xtr);
            mu = ms[0]; sd = ms[1];
            int[] ytr = labels(sp.train);
            System.out.printf("[*] Huan luyen Logistic Regression tren %d mau...%n", sp.train.size());
            modelObj = ML.trainLR(ML.standardizeApply(Xtr, mu, sd), ytr, 0.5, 1000, 1e-4, true, seed);
            pv = ML.predictProba(ML.standardizeApply(Xva, mu, sd), modelObj);
            pt = ML.predictProba(ML.standardizeApply(Xte, mu, sd), modelObj);
            tag = "lexical_logistic_regression";
        } else {
            System.out.println("[*] Chay baseline Rule-based (IP, @, brands, length)...");
            pv = ML.ruleScore(sp.valid);
            pt = ML.ruleScore(sp.test);
            tag = "baseline_rule_based";
        }

        ML.Roc rocVa = ML.rocCurve(yva, pv);
        int bi = ML.argminAbsFprToTarget(rocVa.fpr, 0.01);
        double bestThresh = rocVa.thr[bi];

        double prauc = ML.averagePrecision(yte, pt);
        ML.Roc rocTe = ML.rocCurve(yte, pt);
        double rocauc = ML.auc(rocTe.fpr, rocTe.tpr);
        double r1fpr = ML.recallAtFpr(yte, pt, 0.01);

        int tp = 0, fp = 0, fn = 0;
        for (int i = 0; i < yte.length; i++) {
            boolean pred = pt[i] >= bestThresh;
            if (pred && yte[i] == 1) tp++;
            else if (pred && yte[i] == 0) fp++;
            else if (!pred && yte[i] == 1) fn++;
        }
        double prec = tp / (double) Math.max(1, tp + fp);
        double rec = tp / (double) Math.max(1, tp + fn);
        double f1 = 2 * prec * rec / Math.max(1e-9, prec + rec);

        Metrics m = new Metrics();
        m.modelTag = tag; m.config = configPath; m.seed = seed;
        m.prAuc = prauc; m.rocAuc = rocauc; m.rAt1fpr = r1fpr;
        m.threshold = bestThresh; m.precision = prec; m.recall = rec; m.f1 = f1;
        m.nTrain = sp.train.size(); m.nValid = sp.valid.size(); m.nTest = sp.test.size();
        m.nDedupRemoved = dr.removed;

        new File(outDir).mkdirs();
        try (Writer w = new OutputStreamWriter(new FileOutputStream(outDir + "/metrics.json"), "UTF-8")) {
            w.write(m.toJson());
        }
        try (BufferedWriter w = Csv.writer(outDir + "/test_predictions.csv")) {
            w.write("url,label,prob,verification_time\n");
            for (int i = 0; i < sp.test.size(); i++) {
                Sample s = sp.test.get(i);
                w.write(Csv.escape(s.url) + "," + s.label + "," + String.format(Locale.US, "%.5f", pt[i]) + "," + s.verificationTime + "\n");
            }
        }

        System.out.println("\n--- KET QUA HOAN TAT ---");
        System.out.print(m.toJson());
        return m;
    }

    private static double[] blend(double[] a, double[] b, double w) {
        double[] out = new double[a.length];
        for (int i = 0; i < a.length; i++) out[i] = w * a[i] + (1 - w) * b[i];
        return out;
    }

    private static int[] labels(List<Sample> rows) {
        int[] y = new int[rows.size()];
        for (int i = 0; i < rows.size(); i++) y[i] = rows.get(i).label;
        return y;
    }

    private static String round(double v) {
        return String.format(Locale.US, "%.4f", v);
    }
}
