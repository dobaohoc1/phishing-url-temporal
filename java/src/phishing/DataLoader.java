package phishing;

/** Doc dataset (url,label,verification_time) va dedup theo url_norm + domain+path. */
import java.io.IOException;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

public final class DataLoader {

    private DataLoader() {}

    /** Doc CSV thanh list Sample. Yeu cau header co url,label,verification_time. */
    public static List<Sample> load(String path) throws IOException {
        List<List<String>> all = Csv.readAll(path);
        if (all.isEmpty()) return new ArrayList<>();
        List<String> header = all.get(0);
        int iUrl = header.indexOf("url");
        int iLabel = header.indexOf("label");
        int iTime = header.indexOf("verification_time");
        if (iUrl < 0 || iLabel < 0 || iTime < 0) {
            throw new IllegalArgumentException("CSV thieu cot url/label/verification_time: " + header);
        }
        List<Sample> rows = new ArrayList<>(all.size());
        for (int i = 1; i < all.size(); i++) {
            List<String> r = all.get(i);
            if (r.size() <= Math.max(iUrl, Math.max(iLabel, iTime))) continue;
            String u = r.get(iUrl).trim();
            if (u.isEmpty()) continue;
            int label = Integer.parseInt(r.get(iLabel).trim());
            rows.add(new Sample(u, label, r.get(iTime).trim()));
        }
        return rows;
    }

    /** Dedup theo url_norm va (etld1, path). Gan cac truong dan xuat vao Sample. */
    public static DedupResult dedup(List<Sample> rows) {
        Set<String> seenUrl = new HashSet<>();
        Set<String> seenDp = new HashSet<>();
        List<Sample> out = new ArrayList<>(rows.size());
        for (Sample s : rows) {
            s.urlNorm = UrlUtils.normalize(s.url);
            s.etld1 = UrlUtils.etld1(s.url);
            s.path = UrlUtils.path(s.url);
            String dp = s.etld1 + "|" + s.path;
            if (seenUrl.contains(s.urlNorm) || seenDp.contains(dp)) continue;
            seenUrl.add(s.urlNorm);
            seenDp.add(dp);
            out.add(s);
        }
        return new DedupResult(out, rows.size() - out.size());
    }

    public static final class DedupResult {
        public final List<Sample> rows;
        public final int removed;
        public DedupResult(List<Sample> rows, int removed) {
            this.rows = rows;
            this.removed = removed;
        }
    }
}
