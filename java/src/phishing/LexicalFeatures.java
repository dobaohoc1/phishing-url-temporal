package phishing;

/** 20 dac trung lexical (khong leak label). */
import java.util.List;

public final class LexicalFeatures {

    private LexicalFeatures() {}

    public static final String[] NAMES = {
        "len_url", "len_host", "len_path", "n_dot", "n_dash", "n_us",
        "n_slash", "n_q", "n_eq", "n_pct", "n_at", "n_digits",
        "digit_ratio", "entropy", "n_sub", "has_ip", "has_port",
        "has_at", "is_https", "brand_cnt"
    };

    private static final String[] BRANDS = {
        "paypal", "apple", "google", "facebook", "amazon", "microsoft",
        "bank", "secure", "login", "verify"
    };

    public static double[][] extract(List<Sample> rows) {
        double[][] X = new double[rows.size()][NAMES.length];
        for (int i = 0; i < rows.size(); i++) {
            String u = rows.get(i).url;
            String ul = u.toLowerCase();
            String host = UrlUtils.host(u);
            String path = UrlUtils.path(u);
            int nDigits = 0;
            for (int k = 0; k < u.length(); k++) if (Character.isDigit(u.charAt(k))) nDigits++;
            int nSub = countChar(host, '.');
            double brand = 0;
            for (String b : BRANDS) if (ul.contains(b)) brand++;

            double[] f = {
                u.length(), host.length(), path.length(),
                countChar(u, '.'), countChar(u, '-'), countChar(u, '_'),
                countChar(u, '/'), countChar(u, '?'), countChar(u, '='),
                countChar(u, '%'), countChar(u, '@'),
                nDigits, nDigits / (double) Math.max(1, u.length()),
                entropy(u), nSub,
                hasIp(host) ? 1 : 0, host.contains(":") ? 1 : 0,
                u.contains("@") ? 1 : 0, ul.startsWith("https") ? 1 : 0,
                brand
            };
            X[i] = f;
        }
        return X;
    }

    private static int countChar(String s, char c) {
        int n = 0;
        for (int i = 0; i < s.length(); i++) if (s.charAt(i) == c) n++;
        return n;
    }

    private static boolean hasIp(String host) {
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

    /** Entropy Shannon cua chuoi. */
    public static double entropy(String s) {
        if (s == null || s.isEmpty()) return 0.0;
        int[] cnt = new int[256];
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c < 256) cnt[c]++;
        }
        double n = s.length();
        double h = 0.0;
        for (int c : cnt) {
            if (c > 0) {
                double p = c / n;
                h -= p * (Math.log(p) / Math.log(2));
            }
        }
        return h;
    }
}
