package phishing;

/** Dac trung char n-gram TF-IDF (hashing trick) ket hop lexical — model nang cao. */
import java.util.Arrays;
import java.util.List;

public final class TfidfFeatures {

    private TfidfFeatures() {}

    private static final int V = 1 << 20;   // 1048576 bucket hash
    private static final int NMIN = 2, NMAX = 4;

    public static final class Vocab {
        final double[] idf = new double[V];
    }

    /** CSR thua: moi dong la cap (chi so, gia tri). */
    public static final class CSR {
        public int[][] idx;
        public double[][] val;
        public int dim;
    }

    private static int[] grams(String url) {
        String u = url.toLowerCase();
        int len = u.length();
        int[] tmp = new int[len * (NMAX - NMIN + 1) + 16];
        int m = 0;
        for (int n = NMIN; n <= NMAX; n++) {
            for (int i = 0; i + n <= len; i++) {
                long h = 1;
                for (int k = 0; k < n; k++) h = h * 131 + (u.charAt(i + k) + 7);
                h = (h ^ (h >>> 33)) * 0xff51afd7ed558ccdL;
                h = h ^ (h >>> 33);
                tmp[m++] = (int) ((h & 0x7fffffffL) % V);
            }
        }
        return Arrays.copyOf(tmp, m);
    }

    public static Vocab fit(List<Sample> train) {
        long[] df = new long[V];
        int n = train.size();
        for (Sample s : train) {
            int[] g = grams(s.url);
            Arrays.sort(g);
            int prev = -1;
            for (int h : g) {
                if (h != prev) { df[h]++; prev = h; }
            }
        }
        Vocab v = new Vocab();
        for (int i = 0; i < V; i++) v.idf[i] = Math.log((1.0 + n) / (1.0 + df[i])) + 1.0;
        return v;
    }

    public static CSR transform(List<Sample> rows, Vocab v, double[][] lexical, double lexWeight) {
        int n = rows.size();
        int lexDim = (lexical != null && lexical.length > 0) ? lexical[0].length : 0;
        CSR csr = new CSR();
        csr.idx = new int[n][];
        csr.val = new double[n][];
        csr.dim = V + lexDim;
        for (int i = 0; i < n; i++) {
            int[] g = grams(rows.get(i).url);
            Arrays.sort(g);
            int nd = 0;
            int[] didx = new int[g.length];
            int[] dtf = new int[g.length];
            for (int p = 0; p < g.length; p++) {
                if (nd > 0 && didx[nd - 1] == g[p]) dtf[nd - 1]++;
                else { didx[nd] = g[p]; dtf[nd] = 1; nd++; }
            }
            int total = nd + lexDim;
            int[] oi = new int[total];
            double[] ov = new double[total];
            double normT = 0, normL = 0;
            for (int p = 0; p < nd; p++) {
                double val = (1.0 + Math.log(dtf[p])) * v.idf[didx[p]];
                oi[p] = didx[p]; ov[p] = val; normT += val * val;
            }
            for (int j = 0; j < lexDim; j++) {
                double lv = lexical[i][j] * lexWeight;
                oi[nd + j] = V + j; ov[nd + j] = lv; normL += lv * lv;
            }
            normT = Math.sqrt(normT) + 1e-9;
            normL = Math.sqrt(normL) + 1e-9;
            for (int p = 0; p < nd; p++) ov[p] /= normT;
            for (int p = nd; p < total; p++) ov[p] /= normL;
            csr.idx[i] = oi;
            csr.val[i] = ov;
        }
        return csr;
    }
}
