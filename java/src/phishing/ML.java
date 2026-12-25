package phishing;

/** ML thuan Java: logistic regression (GD), rule-based baseline, va cac metric. */
import java.util.Arrays;
import java.util.List;
import java.util.Random;

public final class ML {

    private ML() {}

    // ---------- Logistic Regression ----------

    public static final class Model {
        public double[] w;
        public double b;
    }

    public static double sigmoid(double z) {
        if (z < -30) z = -30;
        if (z > 30) z = 30;
        return 1.0 / (1.0 + Math.exp(-z));
    }

    /** Chuan hoa: tra ve {mu, sd} theo cot. */
    public static double[][] standardizeFit(double[][] X) {
        int d = X[0].length;
        double[] mu = new double[d], sd = new double[d];
        for (double[] row : X) for (int j = 0; j < d; j++) mu[j] += row[j];
        for (int j = 0; j < d; j++) mu[j] /= X.length;
        for (double[] row : X) for (int j = 0; j < d; j++) sd[j] += Math.pow(row[j] - mu[j], 2);
        for (int j = 0; j < d; j++) sd[j] = Math.sqrt(sd[j] / X.length) + 1e-9;
        return new double[][]{mu, sd};
    }

    public static double[][] standardizeApply(double[][] X, double[] mu, double[] sd) {
        double[][] out = new double[X.length][X[0].length];
        for (int i = 0; i < X.length; i++)
            for (int j = 0; j < X[0].length; j++)
                out[i][j] = (X[i][j] - mu[j]) / sd[j];
        return out;
    }

    /** Train logistic regression bang gradient descent voi class_weight balanced. */
    public static Model trainLR(double[][] X, int[] y, double lr, int epochs, double l2, boolean balanced, long seed) {
        int n = X.length, d = X[0].length;
        Random rnd = new Random(seed);
        Model m = new Model();
        m.w = new double[d];
        m.b = 0.0;
        for (int j = 0; j < d; j++) m.w[j] = rnd.nextGaussian() * 0.01;
        double[] sw = new double[n];
        long n1 = 0;
        for (int yi : y) if (yi == 1) n1++;
        long n0 = n - n1;
        for (int i = 0; i < n; i++) {
            if (balanced) sw[i] = y[i] == 1 ? n / (2.0 * Math.max(1, n1)) : n / (2.0 * Math.max(1, n0));
            else sw[i] = 1.0;
        }
        for (int ep = 0; ep < epochs; ep++) {
            double[] gw = new double[d];
            double gb = 0.0;
            for (int i = 0; i < n; i++) {
                double z = m.b;
                for (int j = 0; j < d; j++) z += X[i][j] * m.w[j];
                double p = sigmoid(z);
                double err = (p - y[i]) * sw[i];
                for (int j = 0; j < d; j++) gw[j] += X[i][j] * err;
                gb += err;
            }
            for (int j = 0; j < d; j++) m.w[j] -= lr * (gw[j] / n + l2 * m.w[j]);
            m.b -= lr * (gb / n);
        }
        return m;
    }

    public static double[] predictProba(double[][] X, Model m) {
        double[] out = new double[X.length];
        for (int i = 0; i < X.length; i++) {
            double z = m.b;
            for (int j = 0; j < m.w.length; j++) z += X[i][j] * m.w[j];
            out[i] = sigmoid(z);
        }
        return out;
    }

    /** Train logistic regression tren du lieu thua (CSR) bang gradient descent. */
    public static Model trainSparse(int[][] idx, double[][] val, int dim, int[] y,
                                    double lr, int epochs, double l2, boolean balanced, long seed) {
        int n = idx.length;
        Random rnd = new Random(seed);
        Model m = new Model();
        m.w = new double[dim];
        for (int j = 0; j < dim; j++) m.w[j] = rnd.nextGaussian() * 0.001;
        m.b = 0.0;
        double[] sw = new double[n];
        long n1 = 0;
        for (int yi : y) if (yi == 1) n1++;
        long n0 = n - n1;
        for (int i = 0; i < n; i++) {
            if (balanced) sw[i] = y[i] == 1 ? n / (2.0 * Math.max(1, n1)) : n / (2.0 * Math.max(1, n0));
            else sw[i] = 1.0;
        }
        for (int ep = 0; ep < epochs; ep++) {
            double[] gw = new double[dim];
            double gb = 0.0;
            for (int i = 0; i < n; i++) {
                int[] ii = idx[i];
                double[] vv = val[i];
                double z = m.b;
                for (int k = 0; k < ii.length; k++) z += m.w[ii[k]] * vv[k];
                double p = sigmoid(z);
                double err = (p - y[i]) * sw[i];
                for (int k = 0; k < ii.length; k++) gw[ii[k]] += vv[k] * err;
                gb += err;
            }
            for (int j = 0; j < dim; j++) m.w[j] -= lr * (gw[j] / n + l2 * m.w[j]);
            m.b -= lr * (gb / n);
        }
        return m;
    }

    public static double[] predictSparse(int[][] idx, double[][] val, Model m) {
        double[] out = new double[idx.length];
        for (int i = 0; i < idx.length; i++) {
            int[] ii = idx[i];
            double[] vv = val[i];
            double z = m.b;
            for (int k = 0; k < ii.length; k++) z += m.w[ii[k]] * vv[k];
            out[i] = sigmoid(z);
        }
        return out;
    }

    // ---------- Rule-based baseline ----------

    private static final String[] RULE_BRANDS = {
        "paypal", "apple", "google", "facebook", "amazon", "microsoft",
        "bank", "secure", "login", "verify", "account", "update"
    };

    public static double[] ruleScore(List<Sample> rows) {
        double[] out = new double[rows.size()];
        for (int i = 0; i < rows.size(); i++) {
            String s = rows.get(i).url;
            String sl = s.toLowerCase();
            double sc = 0;
            for (String b : RULE_BRANDS) if (sl.contains(b)) sc += 2.0;
            String host = UrlUtils.host(s);
            if (isIp(host)) sc += 3.0;
            if (s.contains("@")) sc += 1.5;
            if (countChar(s, '-') >= 3) sc += 1.0;
            if (s.length() > 75) sc += 1.0;
            if (!sl.startsWith("https")) sc += 1.0;
            if (countChar(host, '.') >= 3) sc += 0.5;
            out[i] = sigmoid(sc - 3.0);
        }
        return out;
    }

    private static int countChar(String s, char c) {
        int n = 0;
        for (int i = 0; i < s.length(); i++) if (s.charAt(i) == c) n++;
        return n;
    }

    private static boolean isIp(String host) {
        String[] parts = host.split("\\.");
        if (parts.length != 4) return false;
        for (String p : parts) {
            try {
                int v = Integer.parseInt(p);
                if (v < 0 || v > 255) return false;
            } catch (NumberFormatException e) {
                return false;
            }
        }
        return true;
    }

    // ---------- Metrics ----------

    public static final class Roc {
        public double[] fpr, tpr, thr;
    }

    public static Roc rocCurve(int[] y, double[] p) {
        int n = y.length;
        Integer[] idx = new Integer[n];
        for (int i = 0; i < n; i++) idx[i] = i;
        Arrays.sort(idx, (a, b) -> Double.compare(p[b], p[a]));

        double P = 0, N = 0;
        for (int yi : y) { if (yi == 1) P++; else N++; }

        Roc r = new Roc();
        int npts = n + 1;
        r.fpr = new double[npts];
        r.tpr = new double[npts];
        r.thr = new double[npts];
        r.thr[0] = p[idx[0]] + 1.0;
        double tp = 0, fp = 0;
        for (int i = 0; i < n; i++) {
            if (y[idx[i]] == 1) tp++; else fp++;
            r.tpr[i + 1] = tp / Math.max(1, P);
            r.fpr[i + 1] = fp / Math.max(1, N);
            r.thr[i + 1] = p[idx[i]];
        }
        return r;
    }

    public static double auc(double[] fpr, double[] tpr) {
        double s = 0;
        for (int i = 1; i < fpr.length; i++) {
            s += (fpr[i] - fpr[i - 1]) * (tpr[i] + tpr[i - 1]) / 2.0;
        }
        return s;
    }

    public static double averagePrecision(int[] y, double[] p) {
        int n = y.length;
        Integer[] idx = new Integer[n];
        for (int i = 0; i < n; i++) idx[i] = i;
        Arrays.sort(idx, (a, b) -> Double.compare(p[b], p[a]));
        long P = 0;
        for (int yi : y) if (yi == 1) P++;
        double ap = 0, prevRec = 0;
        long tp = 0, fp = 0;
        for (int i = 0; i < n; i++) {
            if (y[idx[i]] == 1) tp++; else fp++;
            double prec = tp / (double) Math.max(1, tp + fp);
            double rec = tp / (double) Math.max(1, P);
            ap += prec * (rec - prevRec);
            prevRec = rec;
        }
        return ap;
    }

    public static double recallAtFpr(int[] y, double[] p, double target) {
        Roc r = rocCurve(y, p);
        for (int i = 0; i < r.fpr.length; i++) {
            if (r.fpr[i] >= target) return r.tpr[i];
        }
        return r.tpr[r.tpr.length - 1];
    }

    public static int argminAbsFprToTarget(double[] fpr, double target) {
        int best = 0;
        double bestD = Double.MAX_VALUE;
        for (int i = 0; i < fpr.length; i++) {
            double d = Math.abs(fpr[i] - target);
            if (d < bestD) { bestD = d; best = i; }
        }
        return best;
    }
}
