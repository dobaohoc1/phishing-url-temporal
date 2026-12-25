package phishing;

/** Temporal group split: sort theo thoi gian, cut 70/15/15, dam bao overlap domain = 0%. */
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

public final class TemporalSplit {

    private TemporalSplit() {}

    public static SplitResult split(List<Sample> rows, double r1, double r2) {
        List<Sample> sorted = new ArrayList<>(rows);
        sorted.sort(Comparator.comparing(s -> s.verificationTime));

        int n = sorted.size();
        int n1 = (int) (n * r1);
        int n2 = (int) (n * (r1 + r2));

        List<Sample> train = new ArrayList<>(sorted.subList(0, n1));
        List<Sample> valid = new ArrayList<>(sorted.subList(n1, n2));
        List<Sample> test = new ArrayList<>(sorted.subList(n2, n));

        // Fix overlap: domain test trung train -> chuyen ve train
        Set<String> trainDom = domainSet(train);
        Set<String> testDom = domainSet(test);
        Set<String> overlap = new HashSet<>(testDom);
        overlap.retainAll(trainDom);
        if (!overlap.isEmpty()) {
            List<Sample> move = new ArrayList<>();
            List<Sample> keepTest = new ArrayList<>();
            for (Sample s : test) {
                if (overlap.contains(s.etld1)) move.add(s); else keepTest.add(s);
            }
            train.addAll(move);
            train.sort(Comparator.comparing(s -> s.verificationTime));
            test = keepTest;
        }

        Set<String> trD = domainSet(train);
        Set<String> teD = domainSet(test);
        Set<String> inter = new HashSet<>(trD);
        inter.retainAll(teD);
        double rate = teD.isEmpty() ? 0.0 : 100.0 * inter.size() / teD.size();
        if (rate != 0.0) {
            throw new IllegalStateException("LEAKAGE: overlap=" + rate + "%");
        }
        System.out.printf("[split] train=%d valid=%d test=%d overlap=0%%%n",
                train.size(), valid.size(), test.size());
        return new SplitResult(train, valid, test);
    }

    private static Set<String> domainSet(List<Sample> rows) {
        Set<String> s = new HashSet<>();
        for (Sample r : rows) s.add(r.etld1);
        return s;
    }

    public static final class SplitResult {
        public final List<Sample> train, valid, test;
        public SplitResult(List<Sample> train, List<Sample> valid, List<Sample> test) {
            this.train = train; this.valid = valid; this.test = test;
        }
    }
}
