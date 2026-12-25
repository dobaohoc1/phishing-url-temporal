package phishing;

/** Unit tests toi thieu: dedup, split khong overlap, feature khong NaN. */
import java.util.*;

public final class Tests {

    public static void runAll() {
        testDedup();
        testNoOverlap();
        testFeaturesNoNan();
        System.out.println("ALL TESTS PASSED");
    }

    static void testDedup() {
        List<Sample> rows = new ArrayList<>();
        rows.add(new Sample("HTTP://A.com/ ", 1, "2024-01-01"));
        rows.add(new Sample("http://a.com", 1, "2024-01-01"));
        rows.add(new Sample("http://b.com/x", 0, "2024-01-01"));
        DataLoader.DedupResult r = DataLoader.dedup(rows);
        assertTrue(r.removed >= 1 && r.rows.size() < 3, "dedup");
        System.out.println("test_dedup OK");
    }

    static void testNoOverlap() {
        List<Sample> rows = new ArrayList<>();
        for (int i = 0; i < 20; i++) {
            rows.add(new Sample("http://d" + i + ".com/p", i % 2, String.format("2024-01-%02dT00:00:00+00:00", i + 1)));
        }
        for (Sample s : rows) s.etld1 = UrlUtils.etld1(s.url);
        TemporalSplit.SplitResult sp = TemporalSplit.split(rows, 0.7, 0.15);
        Set<String> tr = new HashSet<>(), te = new HashSet<>();
        for (Sample s : sp.train) tr.add(s.etld1);
        for (Sample s : sp.test) te.add(s.etld1);
        tr.retainAll(te);
        assertTrue(tr.isEmpty(), "no overlap");
        System.out.println("test_no_overlap OK");
    }

    static void testFeaturesNoNan() {
        List<Sample> rows = new ArrayList<>();
        rows.add(new Sample("https://paypal-secure-1.tk/login?u=1", 1, "2024-01-01"));
        rows.add(new Sample("https://example.com/a", 0, "2024-01-01"));
        double[][] X = LexicalFeatures.extract(rows);
        for (double[] row : X)
            for (double v : row)
                assertTrue(!Double.isNaN(v), "no NaN");
        assertTrue(X.length == 2 && X[0].length == 20, "shape");
        System.out.println("test_features_no_nan OK");
    }

    private static void assertTrue(boolean cond, String msg) {
        if (!cond) throw new AssertionError("FAIL: " + msg);
    }
}
