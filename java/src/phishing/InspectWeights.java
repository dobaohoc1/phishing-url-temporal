package phishing;

/** In trong so model lexical hoc duoc (giai thich tin hieu). */
import java.util.*;

public final class InspectWeights {

    public void run() throws Exception {
        List<Sample> rows = DataLoader.load("data/processed/dataset.csv");
        DataLoader.DedupResult dr = DataLoader.dedup(rows);
        List<Sample> filtered = new ArrayList<>();
        for (Sample s : dr.rows) if (s.verificationTime.compareTo("2024-01-01") >= 0) filtered.add(s);
        System.out.println("mau 2024+: " + filtered.size());
        TemporalSplit.SplitResult sp = TemporalSplit.split(filtered, 0.7, 0.15);
        double[][] X = LexicalFeatures.extract(sp.train);
        double[][] ms = ML.standardizeFit(X);
        int[] y = new int[sp.train.size()];
        for (int i = 0; i < y.length; i++) y[i] = sp.train.get(i).label;
        ML.Model m = ML.trainLR(ML.standardizeApply(X, ms[0], ms[1]), y, 0.5, 500, 1e-4, true, 42);
        System.out.printf("bias: %.3f%n", m.b);
        Integer[] idx = new Integer[m.w.length];
        for (int i = 0; i < idx.length; i++) idx[i] = i;
        Arrays.sort(idx, (a, b) -> Double.compare(Math.abs(m.w[b]), Math.abs(m.w[a])));
        for (int i : idx) System.out.printf("  %-12s %+.3f%n", LexicalFeatures.NAMES[i], m.w[i]);
    }
}
