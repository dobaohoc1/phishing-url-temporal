package phishing;

/** Tai lap co chon loc cac ket qua mo ta cua paper tyag020 tren dataset cua do an. */
import java.io.BufferedWriter;
import java.util.*;

public final class PaperRepro {

    private static final String[] BRANDS = {
        "paypal", "apple", "google", "facebook", "amazon", "microsoft",
        "netflix", "instagram", "whatsapp", "binance", "outlook",
        "bank", "secure", "login", "verify", "account", "update"
    };

    public void run(String dataPath) throws Exception {
        List<Sample> rows = DataLoader.load(dataPath);
        DataLoader.DedupResult dr = DataLoader.dedup(rows);
        List<Sample> all = dr.rows;

        List<Sample> phish = new ArrayList<>();
        List<Sample> benign = new ArrayList<>();
        for (Sample s : all) {
            if (s.label == 1) phish.add(s); else benign.add(s);
        }

        Set<String> fqdn = new HashSet<>();
        Set<String> domains = new HashSet<>();
        Map<String, Integer> tldCount = new HashMap<>();
        Map<String, Integer> brandCount = new HashMap<>();
        int httpsPhish = 0, subOnlyPhish = 0;
        String tmin = null, tmax = null;
        for (Sample s : phish) {
            String host = UrlUtils.host(s.url);
            fqdn.add(host);
            domains.add(s.etld1);
            tldCount.merge(tldOf(s.etld1), 1, Integer::sum);
            String lo = s.url.toLowerCase();
            if (lo.startsWith("https")) httpsPhish++;
            if (!host.equals(s.etld1)) subOnlyPhish++;
            for (String b : BRANDS) if (lo.contains(b)) brandCount.merge(b, 1, Integer::sum);
            if (tmin == null || s.verificationTime.compareTo(tmin) < 0) tmin = s.verificationTime;
            if (tmax == null || s.verificationTime.compareTo(tmax) > 0) tmax = s.verificationTime;
        }
        int httpsBenign = 0;
        for (Sample s : benign) if (s.url.toLowerCase().startsWith("https")) httpsBenign++;

        int nPhish = phish.size();
        int nFqdn = fqdn.size();
        int nDom = domains.size();
        double fqdnPerDom = nDom == 0 ? 0 : nFqdn / (double) nDom;
        double httpsPct = 100.0 * httpsPhish / Math.max(1, nPhish);
        double subPct = 100.0 * subOnlyPhish / Math.max(1, nPhish);
        double httpsBenignPct = 100.0 * httpsBenign / Math.max(1, benign.size());

        StringBuilder sb = new StringBuilder();
        sb.append("# Tai lap ket qua paper tyag020 tren dataset cua do an\n\n");
        sb.append("Nguon doi chieu: Agarwal & Vasek, \"Examining newly registered phishing domains at scale\",\n");
        sb.append("J. Cybersecurity 2026, 12(1), DOI 10.1093/cybsec/tyag020.\n\n");
        sb.append("Dataset: `").append(dataPath).append("` (PhishTank + Tranco), sau dedup: ")
          .append(all.size()).append(" URL (phish=").append(nPhish).append(", benign=").append(benign.size()).append(").\n\n");

        sb.append("## 1. Thong ke tai lap tren tap phish cua do an\n\n");
        sb.append("| Chi so | Gia tri |\n|---|---|\n");
        sb.append("| So URL phish (sau dedup) | ").append(nPhish).append(" |\n");
        sb.append("| So FQDN duy nhat | ").append(nFqdn).append(" |\n");
        sb.append("| So ten mien (eTLD+1) duy nhat | ").append(nDom).append(" |\n");
        sb.append("| Ty le FQDN/domain | ").append(String.format(Locale.US, "%.3f", fqdnPerDom)).append(" |\n");
        sb.append("| So TLD khac nhau | ").append(tldCount.size()).append(" |\n");
        sb.append("| Ty le dung HTTPS (proxy cho TLS) | ").append(String.format(Locale.US, "%.1f%%", httpsPct)).append(" |\n");
        sb.append("| Ty le phish 'subdomain-only' (host != eTLD+1) | ").append(String.format(Locale.US, "%.1f%%", subPct)).append(" |\n");
        sb.append("| Khoang thoi gian | ").append(tmin).append(" -> ").append(tmax).append(" |\n\n");

        sb.append("## 2. Doi chieu voi paper\n\n");
        sb.append("| Paper (tyag020) | Gia tri paper | Tai lap o do an | Ghi chu |\n|---|---|---|---|\n");
        sb.append("| So ten mien | 15.126 | ").append(nDom).append(" | Khac nguon (CDA feed vs PhishTank) |\n");
        sb.append("| FQDN / domain | 15.975 / 1,056 | ").append(nFqdn).append(" / ")
          .append(String.format(Locale.US, "%.3f", fqdnPerDom)).append(" | Cung xu huong (>1) |\n");
        sb.append("| Vong doi TB | 8,6 ngay (median 1) | N/A | PhishTank khong co ngay go bo |\n");
        sb.append("| Chung chi TLS | >79,3% | HTTPS ").append(String.format(Locale.US, "%.1f%%", httpsPct))
          .append(" | Proxy scheme (thap hon TLS that) |\n");
        sb.append("| Cloudflare | 26% | N/A | Can DNS/AS, offline khong co |\n");
        sb.append("| Dang ky lai | 25,7% | N/A | Can RDAP/whois |\n");
        sb.append("| Phan bo CA/registrar/AS | co | N/A | Can RDAP/CT, offline khong co |\n");
        sb.append("| Phan bo TLD | co (.com khong bat thuong) | xem bang 3 | Tinh duoc tu URL |\n");
        sb.append("| Brand bi mao danh | 58 brand | xem bang 4 | Proxy bang keyword |\n");
        sb.append("| GSB/AV subdomain-only | bo sot trang subdomain | subdomain-only ")
          .append(String.format(Locale.US, "%.1f%%", subPct)).append(" | Do an khong query GSB (offline) |\n\n");

        sb.append("## 3. Top TLD trong tap phish\n\n| TLD | So luong | Ty le |\n|---|---|---|\n");
        for (Map.Entry<String, Integer> e : topN(tldCount, 12)) {
            sb.append("| .").append(e.getKey()).append(" | ").append(e.getValue()).append(" | ")
              .append(String.format(Locale.US, "%.1f%%", 100.0 * e.getValue() / Math.max(1, nPhish))).append(" |\n");
        }
        sb.append("\n## 4. Brand bi mao danh (theo keyword trong URL)\n\n| Brand | So URL |\n|---|---|\n");
        List<Map.Entry<String, Integer>> bt = topN(brandCount, 12);
        if (bt.isEmpty()) sb.append("| (khong co) | 0 |\n");
        for (Map.Entry<String, Integer> e : bt) sb.append("| ").append(e.getKey()).append(" | ").append(e.getValue()).append(" |\n");

        sb.append("\n## 5. Ghi chu tai lap\n\n");
        sb.append("- Do an dung **PhishTank + Tranco** thay cho feed CDA rieng cua paper (paper khong cong khai du lieu).\n");
        sb.append("- Cac chi so can lam giau (lifetime, Cloudflare, registrar/CA/AS, dang ky lai) **khong tai lap** duoc offline.\n");
        sb.append("- Ty le HTTPS cua benign de tham chieu: ").append(String.format(Locale.US, "%.1f%%", httpsBenignPct)).append(".\n");
        sb.append("- Paper khong bao cao PR-AUC/recall (nghien cuu do luong), nen do an bo sung phan ML rieng.\n");

        String report = sb.toString();
        new java.io.File("reports").mkdirs();
        try (BufferedWriter w = new BufferedWriter(new java.io.OutputStreamWriter(
                new java.io.FileOutputStream("reports/paper_repro.md"), "UTF-8"))) {
            w.write(report);
        }
        System.out.println(report);
        System.out.println("[ok] -> reports/paper_repro.md");
    }

    private static String tldOf(String domain) {
        if (domain == null || domain.isEmpty()) return "?";
        String[] p = domain.split("\\.");
        return p[p.length - 1];
    }

    private static List<Map.Entry<String, Integer>> topN(Map<String, Integer> m, int n) {
        List<Map.Entry<String, Integer>> list = new ArrayList<>(m.entrySet());
        list.sort((a, b) -> Integer.compare(b.getValue(), a.getValue()));
        return list.subList(0, Math.min(n, list.size()));
    }
}
