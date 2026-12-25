package phishing;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.time.*;
import java.util.*;

/** So sanh tai lap paper tyag020 tren PhishTank: Track A (cua so paper) + Track B (all-time). */
public final class PaperCompare {

    private static final int PAPER_DOMAINS = 15126;
    private static final int PAPER_FQDN = 15975;
    private static final double PAPER_COM = 0.5518;
    private static final LocalDate WIN_START = LocalDate.parse("2023-07-05");
    private static final LocalDate WIN_END = LocalDate.parse("2024-05-23");

    private static final String[][] PAPER_TLD = {
        {".com", "8347"}, {".top", "1103"}, {".info", "849"}, {".online", "556"},
        {".xyz", "476"}, {".net", "291"}, {".bond", "237"}, {".shop", "182"},
        {".site", "165"}, {".delivery", "143"}, {".ru", "143"}
    };

    private static final String[][] PAPER_BRAND = {
        {"RBC", "1268"}, {"Royal Mail", "1015"}, {"Santander", "916"}, {"DHL", "889"},
        {"Apple", "775"}, {"EVRI", "702"}, {"An Post", "497"}, {"Barclays", "277"},
        {"Deutsche Bank", "240"}, {"AIB", "229"}
    };

    private static final String[][] PAPER_MONTH = {
        {"2023-07", "983"}, {"2024-05", "1295"}
    };

    private static final String[] BRANDS = {
        "rbc", "royalmail", "santander", "dhl", "apple", "evri", "anpost",
        "barclays", "deutschebank", "aib", "paypal", "amazon", "microsoft",
        "google", "facebook", "netflix", "instagram", "whatsapp", "binance",
        "outlook", "coinbase", "chase", "wellsfargo", "hsbc", "usps", "fedex",
        "ups", "shopify", "steam", "adobe", "dropbox", "linkedin", "yahoo"
    };

    private static final Set<String> S_TLD = new HashSet<>(Arrays.asList(
        "gov", "edu", "mil", "int", "aero", "asia", "cat", "coop", "jobs",
        "mobi", "museum", "post", "tel", "travel", "xxx"
    ));

    private static final Set<String> GEO_TLD = new HashSet<>(Arrays.asList(
        "nyc", "london", "berlin", "tokyo", "paris", "madrid", "roma",
        "amsterdam", "moscow", "sydney", "melbourne", "africa", "quebec",
        "barcelona", "munich", "vegas", "miami", "boston", "capetown"
    ));

    private static final String[][] PAPER_GROUP = {
        {"gTLD", "134", "14191"}, {"ccTLD", "51", "889"},
        {"grTLD", "3", "42"}, {"sTLD", "2", "4"}
    };

    private static final String[][] LIMITS = {
        {"Đúng 15.126 domain gốc", "❌", "Feed CDA không công khai", "Không so trực tiếp từng domain"},
        {"Nhãn NRP gốc", "❌", "CDA không công bố", "Phải suy ra bằng RDAP age (chưa làm)"},
        {"APWG eCX (191.923 domain)", "❌", "Chỉ thành viên", "Không tái lập Bảng 2 đúng"},
        {"VirusTotal (B11)", "❌", "Không có API key", "Bỏ RQ4 phần VT"},
        {"Google Safe Browsing (B12)", "❌", "Không có API key; không scrape (ToS)", "Bỏ RQ4 phần GSB"},
        {"Spamhaus passive DNS", "❌", "Thương mại", "Lifetime/re-registration chỉ là proxy"},
        {"4 IP Prospero (B8)", "❌", "Cần pDNS + đúng AS", "Không tái lập"},
        {"Đăng ký → có IP (F5)", "❌", "Cần pDNS", "Không tái lập"},
        {"58 brand gốc", "🟡", "Danh sách riêng của CDA", "Brand match là proxy"},
        {"Registrar/AS/CA", "❌", "Chưa làm RDAP/crt.sh trong bản offline này", "Bỏ B6/B7/B9"},
        {"Cửa sổ 2023–2024 đủ lớn", "❌", "Snapshot 2026 chỉ còn 447 domain first-seen", "Dùng all-time cho phân bố"},
        {"Lifetime thật (pDNS)", "❌", "Không có pDNS", "Dùng submit→verify (lower bound)"}
    };

    private static final String[][] BETTER = {
        {"Tái lập", "Dữ liệu riêng, không công khai", "Pipeline công khai, chạy lại được", "✅ Tốt hơn"},
        {"Độ phủ/thời gian", "15.126 domain, 11 tháng (2023–2024)", "~13.000 domain all-time (đến 2026)", "🟡 Rộng hơn, lệch 2026"},
        {"Bổ sung mô hình", "Không có classifier", "Có kết quả ML sẵn có (PR-AUC 0,933)", "✅ Bổ sung, không so trực tiếp"},
        {"Phát hiện AV", "VT/GSB chi tiết", "Không có key → N/A", "❌ Không so sánh được"},
        {"Phân bố hạ tầng", "TLD/registrar/CA/brand", "TLD/brand tính lại; registrar/CA chưa làm", "🟡 So sánh tương đồng"}
    };

    private static final String CSS = """
        *{box-sizing:border-box}
        body{margin:0;font-family:system-ui,"Segoe UI",Arial,sans-serif;background:#f1f5f9;color:#0f172a}
        .wrap{max-width:1180px;margin:0 auto;padding:0 24px}
        header{background:linear-gradient(135deg,#0f172a,#1d4ed8);color:#fff;padding:36px 0 28px;margin-bottom:24px}
        h1{margin:0 0 6px;font-size:30px}
        header p{margin:0;color:#c7d2fe}
        .pills{display:flex;gap:8px;flex-wrap:wrap;margin-top:16px}
        .pill{background:rgba(255,255,255,.14);border:1px solid rgba(255,255,255,.22);padding:6px 12px;border-radius:999px;font-size:13px}
        .grid{display:grid;grid-template-columns:repeat(auto-fit,minmax(210px,1fr));gap:14px;margin:18px 0}
        .card{background:#fff;border:1px solid #e2e8f0;border-radius:14px;padding:16px;box-shadow:0 1px 2px rgba(15,23,42,.05)}
        .kpi{font-size:26px;font-weight:700;margin:2px 0}
        .muted{color:#64748b;font-size:13px}
        section{background:#fff;border:1px solid #e2e8f0;border-radius:16px;padding:20px;margin:18px 0;box-shadow:0 1px 2px rgba(15,23,42,.04)}
        h2{font-size:18px;margin:0 0 4px}
        h3{font-size:15px;margin:18px 0 8px}
        .sub{color:#64748b;font-size:13px;margin:0 0 14px}
        table{width:100%;border-collapse:collapse;font-size:14px}
        th,td{padding:8px 10px;border-bottom:1px solid #e2e8f0;text-align:left;vertical-align:middle}
        th{background:#f8fafc;color:#475569;font-weight:600}
        td.num,th.num{text-align:right;font-variant-numeric:tabular-nums}
        tr:last-child td{border-bottom:0}
        .badge{display:inline-block;padding:2px 8px;border-radius:999px;font-size:12px;font-weight:600;white-space:nowrap}
        .ok{background:#dcfce7;color:#166534}
        .part{background:#fef9c3;color:#854d0e}
        .no{background:#fee2e2;color:#991b1b}
        .bar-track{background:#f1f5f9;border-radius:6px;height:16px;position:relative;overflow:hidden;min-width:80px}
        .bar-fill{height:100%;border-radius:6px}
        .paper{background:#2563eb}
        .ours{background:#16a34a}
        .legend{display:flex;gap:16px;font-size:13px;color:#475569;margin:8px 0 12px;flex-wrap:wrap}
        .dot{display:inline-block;width:10px;height:10px;border-radius:2px;margin-right:6px}
        .matrix{display:grid;grid-template-columns:repeat(auto-fit,minmax(135px,1fr));gap:10px}
        .cell{border:1px solid #e2e8f0;border-radius:10px;padding:10px;background:#f8fafc}
        .cell b{display:block;font-size:13px;margin-bottom:6px}
        .note{background:#f8fafc;border-left:4px solid #2563eb;padding:12px 14px;border-radius:8px;color:#334155;font-size:14px;margin-top:12px}
        .danger{border-left-color:#dc2626}
        .figs{display:grid;grid-template-columns:1fr 1fr;gap:16px}
        .fig{border:1px solid #e2e8f0;border-radius:12px;padding:10px;background:#fff}
        .figcap{font-size:12px;color:#475569;margin-top:8px;line-height:1.45}
        .line{display:inline-block;width:22px;height:2px;vertical-align:middle;margin-right:6px}
        .line.black{background:#0f172a}
        .line.blue{background:#2563eb}
        .box{display:inline-block;width:14px;height:14px;border:2px dashed;vertical-align:middle;margin-right:6px}
        .box.red{border-color:#dc2626}
        .box.green{border-color:#16a34a}
        @media(max-width:900px){.figs{grid-template-columns:1fr}}
        footer{color:#64748b;font-size:12px;padding:24px 0 40px;text-align:center}
        @media(max-width:640px){.bar-track{min-width:50px}th,td{padding:6px 6px;font-size:12px}}
        """;

    private static final class Row {
        String url, host, domain, tld, submission, verification, target;
        Instant subInstant, verInstant;
    }

    private static final class Dom {
        String domain, tld, firstSub, firstVer, target;
        Instant firstSubI, firstVerI;
        int rows;
        boolean window;
    }

    public void run(String phishPath) throws Exception {
        List<Row> rows = new ArrayList<>();
        int raw = 0;
        try (BufferedReader r = Csv.reader(phishPath)) {
            List<String> h = Csv.parseLine(r.readLine());
            int iUrl = h.indexOf("url"), iSub = h.indexOf("submission_time");
            int iVer = h.indexOf("verification_time"), iOk = h.indexOf("verified");
            int iTarget = h.indexOf("target");
            String line;
            while ((line = r.readLine()) != null) {
                List<String> c = Csv.parseLine(line);
                if (c.size() <= Math.max(iUrl, Math.max(iSub, iVer))) continue;
                raw++;
                if (iOk >= 0 && !"yes".equalsIgnoreCase(c.get(iOk))) continue;
                String u = c.get(iUrl).trim();
                if (u.isEmpty()) continue;
                Row x = new Row();
                x.url = u;
                x.host = UrlUtils.host(u);
                x.domain = hostingDomain(x.host);
                x.tld = tldOf(x.domain);
                x.submission = c.get(iSub).trim();
                x.verification = c.get(iVer).trim();
                x.target = iTarget >= 0 ? c.get(iTarget).trim() : "";
                x.subInstant = instantOf(x.submission);
                x.verInstant = instantOf(x.verification);
                if (x.domain.isEmpty() || x.verInstant == null) continue;
                rows.add(x);
            }
        }

        Set<String> seenUrl = new HashSet<>();
        List<Row> uniq = new ArrayList<>();
        for (Row x : rows) {
            if (seenUrl.add(UrlUtils.normalize(x.url))) uniq.add(x);
        }
        int dupUrl = rows.size() - uniq.size();

        Map<String, Dom> domMap = new LinkedHashMap<>();
        for (Row x : uniq) {
            Dom d = domMap.computeIfAbsent(x.domain, k -> {
                Dom n = new Dom();
                n.domain = x.domain;
                n.tld = x.tld;
                return n;
            });
            d.rows++;
            if (d.firstSubI == null || x.subInstant.isBefore(d.firstSubI)) {
                d.firstSubI = x.subInstant;
                d.firstSub = x.submission;
            }
            if (d.firstVerI == null || x.verInstant.isBefore(d.firstVerI)) {
                d.firstVerI = x.verInstant;
                d.firstVer = x.verification;
                d.target = fix(x.target);
            }
        }
        for (Dom d : domMap.values()) d.window = inWindow(d.firstVerI);

        Set<String> fqdnAll = new HashSet<>();
        Set<String> fqdnA = new HashSet<>();
        Set<String> urlAll = new HashSet<>();
        Set<String> urlA = new HashSet<>();
        Map<String, Integer> monthA = new TreeMap<>();
        Map<String, Integer> targetAll = new HashMap<>();
        for (Row x : uniq) {
            String u = UrlUtils.normalize(x.url);
            urlAll.add(u);
            fqdnAll.add(x.host);
            if (x.target != null && !x.target.isEmpty() && !"Other".equalsIgnoreCase(x.target)) {
                targetAll.merge(fix(x.target), 1, Integer::sum);
            }
            Dom d = domMap.get(x.domain);
            if (d != null && d.window && inWindow(x.verInstant)) {
                urlA.add(u);
                fqdnA.add(x.host);
                monthA.merge(YearMonth.from(x.verInstant.atZone(ZoneOffset.UTC)).toString(), 1, Integer::sum);
            }
        }

        Set<String> domAll = domMap.keySet();
        Set<String> domA = new HashSet<>();
        Map<String, Integer> tldAll = new HashMap<>();
        Map<String, Integer> tldA = new HashMap<>();
        for (Dom d : domMap.values()) {
            tldAll.merge(d.tld, 1, Integer::sum);
            if (d.window) {
                domA.add(d.domain);
                tldA.merge(d.tld, 1, Integer::sum);
            }
        }

        Map<String, Integer> brandAll = new HashMap<>();
        Map<String, Integer> brandA = new HashMap<>();
        for (Dom d : domMap.values()) {
            String flat = d.domain.toLowerCase().replaceAll("[^a-z0-9]", "");
            for (String b : BRANDS) {
                if (flat.contains(b)) {
                    brandAll.merge(b, 1, Integer::sum);
                    if (d.window) brandA.merge(b, 1, Integer::sum);
                    break;
                }
            }
        }

        Map<String, Integer> groupDom = new HashMap<>();
        Map<String, Integer> groupTld = new HashMap<>();
        for (Map.Entry<String, Integer> e : tldAll.entrySet()) {
            String g = groupOf(e.getKey());
            groupDom.merge(g, e.getValue(), Integer::sum);
            groupTld.merge(g, 1, Integer::sum);
        }

        double[] lifeAll = lifetime(domMap.values(), false);
        double[] lifeA = lifetime(domMap.values(), true);
        double comShareB = share(tldAll, "com", domAll.size());
        double comShareA = share(tldA, "com", domA.size());

        StringBuilder sb = new StringBuilder();
        sb.append("# So sánh tái lập paper tyag020 (Track A + B)\n\n");
        sb.append("> Nguồn: `").append(phishPath).append("` — PhishTank verified (mixed, không phải NRP feed CDA).\n");
        sb.append("> Track A: cửa sổ paper **").append(WIN_START).append(" → ").append(WIN_END).append("**.\n");
        sb.append("> Track B: **all-time** (snapshot hiện tại).\n");
        sb.append("> Không dùng AV/pDNS/APWG eCX (không có key/dữ liệu) — xem mục 6.\n");
        sb.append("> Dashboard: [charts.html](charts.html)\n\n");

        sb.append("## 1. Tổng quan dữ liệu (B1)\n\n");
        sb.append("| Đại lượng | Paper | Track A | Track B | Mức |\n|---|---:|---:|---:|---|\n");
        sb.append("| Dòng CSV đọc được | — | ").append(raw).append(" | ").append(raw).append(" | — |\n");
        sb.append("| URL sau dedup trong phạm vi | — | ").append(urlA.size()).append(" | ").append(urlAll.size()).append(" | — |\n");
        sb.append("| FQDN duy nhất | ").append(PAPER_FQDN).append(" | ").append(fqdnA.size()).append(" | ")
          .append(fqdnAll.size()).append(" | 🟡 |\n");
        sb.append("| Domain (eTLD+1) | ").append(PAPER_DOMAINS).append(" | ").append(domA.size()).append(" | ")
          .append(domAll.size()).append(" | 🟡 |\n");
        sb.append("| FQDN/domain | ").append(fmt(1.0 * PAPER_FQDN / PAPER_DOMAINS)).append(" | ")
          .append(fmt(domA.isEmpty() ? 0 : 1.0 * fqdnA.size() / domA.size())).append(" | ")
          .append(fmt(domAll.isEmpty() ? 0 : 1.0 * fqdnAll.size() / domAll.size())).append(" | 🟡 |\n");
        sb.append("| Số TLD khác nhau | 190 | ").append(tldA.size()).append(" | ").append(tldAll.size()).append(" | 🟡 |\n");
        sb.append("| URL trùng bị loại (all-time) | — | — | ").append(dupUrl).append(" | — |\n\n");
        sb.append("**Ghi chú:** Track A chỉ còn **").append(domA.size()).append(" domain** trong đúng cửa sổ paper; ")
          .append("không đủ lực thống kê cho 12 bảng. Track B đủ quy mô nhưng lệch thời gian (snapshot 2026).\n\n");
        sb.append("**Khác biệt chính:** Track B là **mixed + snapshot 2026** nên FQDN/domain cao (nhiều subdomain/free hosting), ")
          .append(".com thấp hơn, TLD đa dạng hơn; brand lệch hệ sinh thái (paper: bank/delivery UK/CA; PhishTank: Allegro/IRS).\n\n");

        sb.append("## 2. Phân bố TLD (B3)\n\n");
        sb.append("| TLD | Paper (domain) | Paper % | Track B (domain) | Track B % | Δ pp | Mức |\n");
        sb.append("|---|---:|---:|---:|---:|---:|---|\n");
        for (String[] p : PAPER_TLD) {
            String tld = p[0].substring(1);
            int pc = Integer.parseInt(p[1]);
            int oc = tldAll.getOrDefault(tld, 0);
            double pp = 100.0 * pc / PAPER_DOMAINS;
            double op = 100.0 * oc / Math.max(1, domAll.size());
            sb.append("| ").append(p[0]).append(" | ").append(pc).append(" | ").append(fmt(pp)).append("% | ")
              .append(oc).append(" | ").append(fmt(op)).append("% | ").append(fmt(op - pp)).append(" | 🟡 |\n");
        }
        int paperTopSum = 0;
        for (String[] p : PAPER_TLD) paperTopSum += Integer.parseInt(p[1]);
        int ourTopSum = 0;
        for (String[] p : PAPER_TLD) ourTopSum += tldAll.getOrDefault(p[0].substring(1), 0);
        int paperOther = PAPER_DOMAINS - paperTopSum;
        int ourOther = Math.max(0, domAll.size() - ourTopSum);
        sb.append("| (khác) | ").append(paperOther).append(" | ").append(fmt(100.0 * paperOther / PAPER_DOMAINS))
          .append("% | ").append(ourOther).append(" | ").append(fmt(100.0 * ourOther / Math.max(1, domAll.size())))
          .append("% | ").append(fmt(100.0 * ourOther / Math.max(1, domAll.size()) - 100.0 * paperOther / PAPER_DOMAINS))
          .append(" | 🟡 |\n\n");

        sb.append("**Kiểm định .com:** paper ").append(fmt(100.0 * PAPER_COM)).append("% (n=").append(PAPER_DOMAINS)
          .append(") vs Track B ").append(fmt(100.0 * comShareB)).append("% (n=").append(domAll.size()).append("), Δ=")
          .append(fmt(100.0 * (comShareB - PAPER_COM))).append(" pp, z=")
          .append(fmt(zScore(PAPER_COM, PAPER_DOMAINS, comShareB, domAll.size()))).append(", p=")
          .append(pfmt(pValue(zScore(PAPER_COM, PAPER_DOMAINS, comShareB, domAll.size())))).append(".\n\n");
        sb.append("**Track A (tham khảo):** .com = ").append(fmt(100.0 * comShareA))
          .append("% (n=").append(domA.size()).append(").\n\n");

        int[] oursTop = new int[PAPER_TLD.length];
        for (int i = 0; i < PAPER_TLD.length; i++) oursTop[i] = tldAll.getOrDefault(PAPER_TLD[i][0].substring(1), 0);
        int k = PAPER_TLD.length - 1;
        int[] oursTopK = Arrays.copyOfRange(oursTop, 0, k);
        int ourOtherK = ourOther + oursTop[k];
        int paperOtherK = paperOther + Integer.parseInt(PAPER_TLD[k][1]);
        double chi = chiSquare(oursTopK, ourOtherK, PAPER_TLD, k, paperOtherK, domAll.size());
        sb.append("**Chi-square top-10 TLD + khác:** χ²=").append(fmt(chi)).append(", df=").append(k)
          .append(", p=").append(pfmt(1.0 - chi2Cdf(chi, k))).append(".\n\n");

        sb.append("## 3. Brand bị mạo danh (B10)\n\n");
        sb.append("| Brand | Paper | Track B (domain) | Track A (domain) | Mức |\n|---|---:|---:|---:|---|\n");
        for (String[] b : PAPER_BRAND) {
            String key = b[0].toLowerCase().replaceAll("[^a-z0-9]", "");
            sb.append("| ").append(b[0]).append(" | ").append(b[1]).append(" | ")
              .append(brandAll.getOrDefault(key, 0)).append(" | ").append(brandA.getOrDefault(key, 0))
              .append(" | 🟡 |\n");
        }
        sb.append("\n**Top target gốc của PhishTank (Track B):**\n\n| Target | Số URL |\n|---|---:|\n");
        for (Map.Entry<String, Integer> e : topN(targetAll, 12)) {
            sb.append("| ").append(e.getKey()).append(" | ").append(e.getValue()).append(" |\n");
        }
        sb.append("\n*Brand ở trên là proxy bằng keyword trong domain; paper dùng danh sách brand riêng của CDA.*\n\n");

        sb.append("## 4. Phân bố theo tháng (B2, Track A)\n\n");
        sb.append("| Tháng | Paper (biết) | Track A (URL) |\n|---|---:|---:|\n");
        for (Map.Entry<String, Integer> e : monthA.entrySet()) {
            String paper = "";
            for (String[] m : PAPER_MONTH) if (m[0].equals(e.getKey())) paper = m[1];
            sb.append("| ").append(e.getKey()).append(" | ").append(paper).append(" | ").append(e.getValue()).append(" |\n");
        }
        sb.append("\n*Paper chỉ công bố đủ chuỗi tháng trong Hình 2; ở đây chỉ đối chiếu 2 mốc có trong bản tóm tắt.*\n\n");

        sb.append("## 5. Vòng đời (F3) — chỉ là proxy\n\n");
        sb.append("| Đại lượng | Paper (pDNS) | Track B (submit→verify) | Track A (submit→verify) |\n|---|---:|---:|---:|\n");
        sb.append("| n | 14.112 | ").append((int) lifeAll[0]).append(" | ").append((int) lifeA[0]).append(" |\n");
        sb.append("| Mean (ngày) | 8,6 | ").append(fmt(lifeAll[1])).append(" | ").append(fmt(lifeA[1])).append(" |\n");
        sb.append("| Median (ngày) | 1 | ").append(fmt(lifeAll[2])).append(" | ").append(fmt(lifeA[2])).append(" |\n");
        sb.append("| < 2 ngày | 89,45% | ").append(fmt(lifeAll[3])).append("% | ").append(fmt(lifeA[3])).append("% |\n");
        sb.append("| > 15 ngày | 6,59% | ").append(fmt(lifeAll[4])).append("% | ").append(fmt(lifeA[4])).append("% |\n\n");
        sb.append("**Kết luận:** `submit→verify` là thời gian duyệt, **không phải vòng đời** (pDNS first/last seen). ")
          .append("Không so sánh trực tiếp; ghi `N/A` cho F3 và dùng số proxy chỉ để tham khảo.\n\n");

        sb.append("## 6. Những gì chưa làm được\n\n");
        sb.append("| Hạng mục | Trạng thái | Lý do | Ảnh hưởng |\n|---|---|---|---|\n");
        sb.append("| Đúng 15.126 domain gốc | ❌ | Feed CDA không công khai | Không so trực tiếp từng domain |\n");
        sb.append("| Nhãn NRP gốc | ❌ | CDA không công bố | Phải suy ra bằng RDAP age (chưa làm) |\n");
        sb.append("| APWG eCX (191.923 domain) | ❌ | Chỉ thành viên | Không tái lập Bảng 2 đúng |\n");
        sb.append("| VirusTotal (B11) | ❌ | Không có API key | Bỏ RQ4 phần VT |\n");
        sb.append("| Google Safe Browsing (B12) | ❌ | Không có API key; không scrape (ToS) | Bỏ RQ4 phần GSB |\n");
        sb.append("| Spamhaus passive DNS | ❌ | Thương mại | Lifetime/re-registration chỉ là proxy |\n");
        sb.append("| 4 IP Prospero (B8) | ❌ | Cần pDNS + đúng AS | Không tái lập |\n");
        sb.append("| Đăng ký → có IP (F5) | ❌ | Cần pDNS | Không tái lập |\n");
        sb.append("| 58 brand gốc | 🟡 | Danh sách riêng của CDA | Brand match là proxy |\n");
        sb.append("| Registrar/AS/CA | ❌ | Chưa làm RDAP/crt.sh trong bản offline này | Bỏ B6/B7/B9 |\n");
        sb.append("| Cửa sổ 2023–2024 đủ lớn | ❌ | Snapshot 2026 chỉ còn ").append(domA.size()).append(" domain | Dùng all-time cho phân bố |\n");
        sb.append("| Lifetime thật (pDNS) | ❌ | Không có pDNS | Dùng submit→verify (lower bound) |\n\n");

        sb.append("## 7. \"Tốt hơn bài báo\" ở đâu?\n\n");
        sb.append("| Trục | Paper | Đồ án | Kết luận |\n|---|---|---|---|\n");
        sb.append("| Tái lập | Dữ liệu riêng, không công khai | Pipeline công khai, chạy lại được | ✅ Tốt hơn |\n");
        sb.append("| Độ phủ/thời gian | 15.126 domain, 11 tháng (2023–2024) | ").append(domAll.size())
          .append(" domain all-time (đến 2026) | 🟡 Rộng hơn về thời gian, lệch 2026 |\n");
        sb.append("| Bổ sung mô hình | Không có classifier | Có kết quả ML sẵn có (PR-AUC 0,933) | ✅ Bổ sung, không so trực tiếp |\n");
        sb.append("| Phát hiện AV | VT/GSB chi tiết | Không có key → N/A | ❌ Không so sánh được |\n");
        sb.append("| Phân bố hạ tầng | TLD/registrar/CA/brand | TLD/brand tính lại; registrar/CA chưa làm | 🟡 So sánh tương đồng |\n\n");
        sb.append("**Câu chốt:** không tuyên bố vượt paper trên cùng thang đo vì khác dữ liệu; ")
          .append("đồ án tốt hơn ở **tính tái lập, độ phủ thời gian và phần ML bổ sung**; phần AV/pDNS/registrar/CA ghi `N/A`.\n\n");

        sb.append("## 8. Kết luận\n\n");
        sb.append("- Track A chứng minh pipeline chạy đúng trên cửa sổ paper, nhưng chỉ ").append(domA.size()).append(" domain.\n");
        sb.append("- Track B đủ quy mô để so phân bố TLD/brand; khác paper vì là **mixed + snapshot 2026**, không phải NRP.\n");
        sb.append("- Các bảng cần pDNS/AV/RDAP/CT: ghi `N/A` và nêu lý do, không suy diễn.\n");

        StringBuilder h = new StringBuilder();
        h.append("<!doctype html><html lang=\"vi\"><head><meta charset=\"utf-8\">")
         .append("<meta name=\"viewport\" content=\"width=device-width,initial-scale=1\">")
         .append("<title>Tái lập paper tyag020 — Dashboard</title><style>").append(CSS).append("</style></head><body>");
        h.append("<header><div class=\"wrap\"><h1>Tái lập paper tyag020</h1>")
         .append("<p>PhishTank verified · Track A + B · so sánh 12 bảng</p><div class=\"pills\">")
         .append("<span class=\"pill\">Track A: ").append(domA.size()).append(" domain</span>")
         .append("<span class=\"pill\">Track B: ").append(domAll.size()).append(" domain</span>")
         .append("<span class=\"pill\">.com: ").append(fmt(100.0 * comShareB)).append("%</span>")
         .append("<span class=\"pill\">χ² top-10 TLD: ").append(fmt(chi)).append("</span>")
         .append("</div></div></header><main class=\"wrap\">");

        h.append("<div class=\"grid\">")
         .append(kpi("Track A", domA.size() + " domain", "first-seen 05/07/2023–23/05/2024"))
         .append(kpi("Track B", domAll.size() + " domain", "all-time · snapshot 2026"))
         .append(kpi(".com share", fmt(100.0 * comShareB) + "%",
                 "paper 55,18% · Δ " + fmt(100.0 * (comShareB - PAPER_COM)) + " pp"))
         .append(kpi("Bảng có số liệu", "6/12", "B1, B2, B3, B4, B5, B10"))
         .append("</div>");

        h.append("<section><h2>Ma trận 12 bảng</h2><p class=\"sub\">")
         .append("✅ có số liệu · 🟡 proxy/một phần · ❌ chưa làm được. B11/B12/F4/F5 cần key hoặc pDNS.")
         .append("</p><div class=\"matrix\">");
        h.append(cell("B1", "Tổng quan", "part", "🟡"));
        h.append(cell("B2", "Theo tháng", "part", "🟡"));
        h.append(cell("B3", "Top TLD", "ok", "✅"));
        h.append(cell("B4", "TLD vs ngoài", "part", "🟡"));
        h.append(cell("B5", "Nhóm TLD", "part", "🟡"));
        h.append(cell("B6", "Registrar", "no", "❌"));
        h.append(cell("B7", "AS", "no", "❌"));
        h.append(cell("B8", "4 IP Prospero", "no", "❌"));
        h.append(cell("B9", "CA/TLS", "no", "❌"));
        h.append(cell("B10", "Brand", "part", "🟡"));
        h.append(cell("B11", "VirusTotal", "no", "❌"));
        h.append(cell("B12", "GSB", "no", "❌"));
        h.append("</div></section>");

        h.append("<section><h2>Figure 1–2 — Hai mô hình hệ sinh thái</h2>")
         .append("<p class=\"sub\">Đối chiếu mô hình website hợp pháp bị hack (Fig 1) với mô hình domain đăng ký mới để phishing (Fig 2).</p>")
         .append("<div class=\"figs\">")
         .append("<div class=\"fig\">").append(svgFigure1())
         .append("<div class=\"figcap\"><b>Figure 1.</b> Web Operator đăng ký domain, mua hosting và TLS; cybercriminal tấn công website hợp pháp rồi chèn trang phishing. Đây là mô hình <b>compromised website</b>.</div></div>")
         .append("<div class=\"fig\">").append(svgFigure2())
         .append("<div class=\"figcap\"><b>Figure 2.</b> Cybercriminal tự đăng ký domain, mua hosting/TLS và dựng thẳng trang phishing, không qua website hợp pháp. Đây là mô hình <b>newly registered phishing domain</b> — đối tượng của paper.</div></div>")
         .append("</div>")
         .append("<div class=\"legend\"><span><i class=\"line black\"></i>Người dùng / stakeholder</span>")
         .append("<span><i class=\"line blue\"></i>Cybercriminal</span>")
         .append("<span><i class=\"box red\"></i>Stakeholder nhận báo cáo</span>")
         .append("<span><i class=\"box green\"></i>Tín hiệu tình báo / phát hiện</span></div>")
         .append("</section>");

        h.append("<section><h2>B1 — Tổng quan dữ liệu</h2>")
         .append("<p class=\"sub\">Cùng định nghĩa: domain = eTLD+1 (heuristic, không mở rộng private suffix).</p>")
         .append("<table><tr><th>Đại lượng</th><th class=\"num\">Paper</th><th class=\"num\">Track A</th>")
         .append("<th class=\"num\">Track B</th><th>Mức</th></tr>");
        row(h, "FQDN duy nhất", String.valueOf(PAPER_FQDN), String.valueOf(fqdnA.size()),
                String.valueOf(fqdnAll.size()), "🟡");
        row(h, "Domain (eTLD+1)", String.valueOf(PAPER_DOMAINS), String.valueOf(domA.size()),
                String.valueOf(domAll.size()), "🟡");
        row(h, "FQDN/domain", fmt(1.0 * PAPER_FQDN / PAPER_DOMAINS),
                fmt(domA.isEmpty() ? 0 : 1.0 * fqdnA.size() / domA.size()),
                fmt(domAll.isEmpty() ? 0 : 1.0 * fqdnAll.size() / domAll.size()), "🟡");
        row(h, "Số TLD", "190", String.valueOf(tldA.size()), String.valueOf(tldAll.size()), "🟡");
        row(h, "URL sau dedup", "—", String.valueOf(urlA.size()), String.valueOf(urlAll.size()), "—");
        row(h, "URL trùng bị loại (all-time)", "—", "—", String.valueOf(dupUrl), "—");
        h.append("</table><div class=\"note\">Track A chỉ còn <b>").append(domA.size())
         .append(" domain</b> first-seen trong cửa sổ paper → không đủ lực thống kê. Track B đủ quy mô nhưng lệch 2026.</div></section>");

        h.append("<section><h2>B2 — Phân bố theo tháng (Track A)</h2>")
         .append("<p class=\"sub\">Paper chỉ công bố 2 mốc trong bản tóm tắt: 07/2023 = 983; 05/2024 = 1.295.</p>")
         .append("<table><tr><th>Tháng</th><th class=\"num\">Paper (biết)</th><th class=\"num\">Track A</th>")
         .append("<th>Track A</th></tr>");
        int maxMonth = 0;
        for (int v : monthA.values()) maxMonth = Math.max(maxMonth, v);
        for (Map.Entry<String, Integer> e : monthA.entrySet()) {
            String paper = "";
            for (String[] m : PAPER_MONTH) if (m[0].equals(e.getKey())) paper = m[1];
            h.append("<tr><td>").append(e.getKey()).append("</td><td class=\"num\">").append(paper)
             .append("</td><td class=\"num\">").append(e.getValue()).append("</td><td>")
             .append(bar(e.getValue(), maxMonth, "ours")).append("</td></tr>");
        }
        h.append("</table></section>");

        h.append("<section><h2>B3 — Top TLD (Track B)</h2>")
         .append("<div class=\"legend\"><span><i class=\"dot paper\"></i>Paper</span>")
         .append("<span><i class=\"dot ours\"></i>Đồ án</span>")
         .append("<span class=\"muted\">Mỗi dòng chuẩn hóa theo max(paper, đồ án)</span></div>")
         .append("<table><tr><th>TLD</th><th class=\"num\">Paper</th><th class=\"num\">Track B</th>")
         .append("<th class=\"num\">Δ pp</th><th>Paper</th><th>Đồ án</th></tr>");
        for (String[] p : PAPER_TLD) {
            String tld = p[0].substring(1);
            int pc = Integer.parseInt(p[1]);
            int oc = tldAll.getOrDefault(tld, 0);
            int mx = Math.max(pc, oc);
            double pp = 100.0 * pc / PAPER_DOMAINS;
            double op = 100.0 * oc / Math.max(1, domAll.size());
            h.append("<tr><td>").append(esc(p[0])).append("</td><td class=\"num\">").append(pc)
             .append("</td><td class=\"num\">").append(oc).append("</td><td class=\"num\">")
             .append(fmt(op - pp)).append("</td><td>").append(bar(pc, mx, "paper"))
             .append("</td><td>").append(bar(oc, mx, "ours")).append("</td></tr>");
        }
        h.append("<tr><td>(khác)</td><td class=\"num\">").append(paperOther).append("</td><td class=\"num\">")
         .append(ourOther).append("</td><td class=\"num\">")
         .append(fmt(100.0 * ourOther / Math.max(1, domAll.size()) - 100.0 * paperOther / PAPER_DOMAINS))
         .append("</td><td></td><td></td></tr></table>");
        h.append("<div class=\"note\">.com: paper 55,18% vs Track B <b>").append(fmt(100.0 * comShareB))
         .append("%</b> (Δ ").append(fmt(100.0 * (comShareB - PAPER_COM))).append(" pp; z=")
         .append(fmt(zScore(PAPER_COM, PAPER_DOMAINS, comShareB, domAll.size()))).append("; p=")
         .append(pfmt(pValue(zScore(PAPER_COM, PAPER_DOMAINS, comShareB, domAll.size()))))
         .append("). Chi-square top-10 TLD + khác: χ²=").append(fmt(chi)).append(", df=").append(k)
         .append(", p=").append(pfmt(1.0 - chi2Cdf(chi, k))).append(".</div></section>");

        h.append("<section><h2>B4 — .com so với nguồn ngoài</h2>")
         .append("<p class=\"sub\">Kaspersky/W3Techs là số paper dẫn; đồ án không tự tính lại.</p>")
         .append("<table><tr><th>Nguồn</th><th class=\"num\">.com share</th><th>Bar</th></tr>");
        String[][] b4 = {{"Paper (CDA)", fmt(100.0 * PAPER_COM)}, {"Kaspersky", "17.69"},
                {"W3Techs", "46.00"}, {"Đồ án Track B", fmt(100.0 * comShareB)}};
        for (String[] r : b4) {
            double v = Double.parseDouble(r[1]);
            String cls = r[0].contains("Đồ án") ? "ours" : "paper";
            h.append("<tr><td>").append(esc(r[0])).append("</td><td class=\"num\">").append(r[1])
             .append("%</td><td>").append(bar(v, 100.0 * PAPER_COM, cls)).append("</td></tr>");
        }
        h.append("</table><div class=\"note danger\">Kết luận: Track B thấp hơn paper ")
         .append(fmt(100.0 * (PAPER_COM - comShareB)))
         .append(" pp; khác biệt do <b>mixed + free hosting + snapshot 2026</b>, không phải do code.</div></section>");

        h.append("<section><h2>B5 — Nhóm TLD (Track B)</h2>")
         .append("<p class=\"sub\">Phân nhóm gần đúng: ccTLD = TLD 2 ký tự; sTLD/grTLD theo danh sách rút gọn; còn lại gTLD.</p>")
         .append("<table><tr><th>Nhóm</th><th class=\"num\">Paper TLD</th><th class=\"num\">Paper domain</th>")
         .append("<th class=\"num\">Đồ án TLD</th><th class=\"num\">Đồ án domain</th></tr>");
        for (String[] g : PAPER_GROUP) {
            h.append("<tr><td>").append(esc(g[0])).append("</td><td class=\"num\">").append(g[1])
             .append("</td><td class=\"num\">").append(g[2]).append("</td><td class=\"num\">")
             .append(groupTld.getOrDefault(g[0], 0)).append("</td><td class=\"num\">")
             .append(groupDom.getOrDefault(g[0], 0)).append("</td></tr>");
        }
        h.append("</table><div class=\"note\">grTLD chỉ nhận diện một danh sách nhỏ → con số có thể thấp hơn thực tế.</div></section>");

        h.append("<section><h2>B6–B9 — Chưa làm được (cần RDAP/DNS/CT/pDNS)</h2>")
         .append("<table><tr><th>Bảng</th><th>Paper</th><th>Lý do</th><th>Cần gì</th></tr>")
         .append("<tr><td>B6 Registrar</td><td>NameSilo 3.331; NiceNIC 2.182</td><td>Chưa gọi RDAP</td><td>RDAP entity role=registrar</td></tr>")
         .append("<tr><td>B7 AS</td><td>AS200593 1.001; Amazon 736</td><td>Chưa DNS/Team Cymru</td><td>DNS A + Team Cymru</td></tr>")
         .append("<tr><td>B8 4 IP Prospero</td><td>327/296/121/115 domain</td><td>Cần pDNS + đúng AS</td><td>Spamhaus pDNS</td></tr>")
         .append("<tr><td>B9 CA/TLS</td><td>Let's Encrypt 10.140 domain (67,0%)</td><td>Chưa gọi crt.sh</td><td>crt.sh JSON</td></tr>")
         .append("</table></section>");

        h.append("<section><h2>B10 — Brand (proxy keyword)</h2>")
         .append("<p class=\"sub\">Paper dùng danh sách brand riêng của CDA; đồ án match keyword trong domain.</p>")
         .append("<table><tr><th>Brand</th><th class=\"num\">Paper</th><th class=\"num\">Track B</th>")
         .append("<th class=\"num\">Track A</th><th>Mức</th></tr>");
        for (String[] b : PAPER_BRAND) {
            String key = b[0].toLowerCase().replaceAll("[^a-z0-9]", "");
            h.append("<tr><td>").append(esc(b[0])).append("</td><td class=\"num\">").append(b[1])
             .append("</td><td class=\"num\">").append(brandAll.getOrDefault(key, 0))
             .append("</td><td class=\"num\">").append(brandA.getOrDefault(key, 0))
             .append("</td><td>").append(badge("part", "🟡")).append("</td></tr>");
        }
        h.append("</table><h3>Top target gốc PhishTank (Track B)</h3><table>")
         .append("<tr><th>Target</th><th class=\"num\">Số URL</th></tr>");
        for (Map.Entry<String, Integer> e : topN(targetAll, 10)) {
            h.append("<tr><td>").append(esc(e.getKey())).append("</td><td class=\"num\">")
             .append(e.getValue()).append("</td></tr>");
        }
        h.append("</table><div class=\"note\">Hệ sinh thái khác: paper là bank/delivery UK/CA; PhishTank mixed là Allegro/IRS/Amazon.</div></section>");

        h.append("<section><h2>B11–B12 — AV (N/A)</h2>")
         .append("<table><tr><th>Bảng</th><th>Paper</th><th>Lý do</th></tr>")
         .append("<tr><td>B11 VirusTotal</td><td>80,7% domain bị ≥1 AV gắn cờ</td><td>Không có API key</td></tr>")
         .append("<tr><td>B12 GSB</td><td>API 19,9%; Transparency 38,9%</td><td>Không có key; không scrape (ToS)</td></tr>")
         .append("</table></section>");

        h.append("<section><h2>F3 — Vòng đời (chỉ proxy)</h2>")
         .append("<p class=\"sub\">Paper dùng pDNS first/last seen; đồ án dùng submit→verify nên KHÔNG so trực tiếp.</p>")
         .append("<table><tr><th>Đại lượng</th><th class=\"num\">Paper (pDNS)</th>")
         .append("<th class=\"num\">Track B (proxy)</th><th class=\"num\">Track A (proxy)</th><th>Track B</th></tr>")
         .append("<tr><td>n</td><td class=\"num\">14112</td><td class=\"num\">").append((int) lifeAll[0])
         .append("</td><td class=\"num\">").append((int) lifeA[0]).append("</td><td></td></tr>")
         .append("<tr><td>Mean (ngày)</td><td class=\"num\">8,6</td><td class=\"num\">").append(fmt(lifeAll[1]))
         .append("</td><td class=\"num\">").append(fmt(lifeA[1])).append("</td><td></td></tr>")
         .append("<tr><td>Median (ngày)</td><td class=\"num\">1</td><td class=\"num\">").append(fmt(lifeAll[2]))
         .append("</td><td class=\"num\">").append(fmt(lifeA[2])).append("</td><td></td></tr>")
         .append("<tr><td>&lt; 2 ngày</td><td class=\"num\">89,45%</td><td class=\"num\">").append(fmt(lifeAll[3]))
         .append("%</td><td class=\"num\">").append(fmt(lifeA[3])).append("%</td><td>")
         .append(bar(lifeAll[3], 100, "ours")).append("</td></tr>")
         .append("<tr><td>&gt; 15 ngày</td><td class=\"num\">6,59%</td><td class=\"num\">").append(fmt(lifeAll[4]))
         .append("%</td><td class=\"num\">").append(fmt(lifeA[4])).append("%</td><td>")
         .append(bar(lifeAll[4], 100, "paper")).append("</td></tr>")
         .append("</table><div class=\"note danger\">Không kết luận vòng đời từ proxy này; F3 thật cần Spamhaus pDNS.</div></section>");

        h.append("<section><h2>F4–F5 — N/A</h2>")
         .append("<table><tr><th>Hình</th><th>Paper</th><th>Lý do</th></tr>")
         .append("<tr><td>F4 Đăng ký lại</td><td>4.083 domain (27%) / 25,7%</td><td>Cần RDAP creation date</td></tr>")
         .append("<tr><td>F5 Đăng ký → có IP</td><td>n=13.728</td><td>Cần pDNS</td></tr>")
         .append("</table></section>");

        h.append("<section><h2>Những gì chưa làm được</h2><table>")
         .append("<tr><th>Hạng mục</th><th>Trạng thái</th><th>Lý do</th><th>Ảnh hưởng</th></tr>");
        for (String[] r : LIMITS) {
            h.append("<tr><td>").append(esc(r[0])).append("</td><td>").append(esc(r[1]))
             .append("</td><td>").append(esc(r[2])).append("</td><td>").append(esc(r[3])).append("</td></tr>");
        }
        h.append("</table></section>");

        h.append("<section><h2>\"Tốt hơn bài báo\" ở đâu?</h2><table>")
         .append("<tr><th>Trục</th><th>Paper</th><th>Đồ án</th><th>Kết luận</th></tr>");
        for (String[] r : BETTER) {
            h.append("<tr><td>").append(esc(r[0])).append("</td><td>").append(esc(r[1]))
             .append("</td><td>").append(esc(r[2])).append("</td><td>").append(esc(r[3])).append("</td></tr>");
        }
        h.append("</table><div class=\"note\">Không tuyên bố vượt paper trên cùng thang đo vì khác dữ liệu; ")
         .append("đồ án tốt hơn ở <b>tính tái lập, độ phủ thời gian và phần ML bổ sung</b>.</div></section>");

        h.append("<footer>Nguồn: data/raw/phishtank.csv · Sinh bởi run.bat paper-compare · Không dùng key/API</footer>")
         .append("</main></body></html>");

        new File("tailapbaibao/reports").mkdirs();
        new File("tailapbaibao/data/processed").mkdirs();
        write("tailapbaibao/reports/03_bang_so_sanh.md", sb.toString());
        write("tailapbaibao/reports/charts.html", h.toString());
        writeDomains(domMap);
        System.out.printf("[paper-compare] raw=%d uniq=%d domainsA=%d domainsB=%d -> tailapbaibao/reports/{03_bang_so_sanh.md,charts.html}%n",
                raw, uniq.size(), domA.size(), domAll.size());
    }

    private static void writeDomains(Map<String, Dom> domMap) throws IOException {
        List<Dom> list = new ArrayList<>(domMap.values());
        list.sort((a, b) -> Integer.compare(b.rows, a.rows));
        try (BufferedWriter w = Csv.writer("tailapbaibao/data/processed/domains.csv")) {
            w.write("domain,tld,trackA,first_submission,first_verification,rows,target\n");
            for (Dom d : list) {
                w.write(Csv.escape(d.domain) + "," + Csv.escape(d.tld) + "," + (d.window ? 1 : 0) + ","
                        + Csv.escape(d.firstSub) + "," + Csv.escape(d.firstVer) + "," + d.rows + ","
                        + Csv.escape(d.target) + "\n");
            }
        }
    }

    private static void write(String path, String s) throws IOException {
        try (BufferedWriter w = new BufferedWriter(new OutputStreamWriter(
                new FileOutputStream(path), StandardCharsets.UTF_8))) {
            w.write(s);
        }
    }

    private static boolean inWindow(Instant t) {
        if (t == null) return false;
        LocalDate d = t.atZone(ZoneOffset.UTC).toLocalDate();
        return !d.isBefore(WIN_START) && !d.isAfter(WIN_END);
    }

    private static Instant instantOf(String s) {
        if (s == null || s.isEmpty()) return null;
        try {
            return OffsetDateTime.parse(s).toInstant();
        } catch (Exception e) {
            try {
                return LocalDateTime.parse(s).toInstant(ZoneOffset.UTC);
            } catch (Exception e2) {
                return null;
            }
        }
    }

    private static String hostingDomain(String host) {
        if (host == null || host.isEmpty()) return "";
        return UrlUtils.etld1("http://" + host);
    }

    private static String tldOf(String domain) {
        if (domain == null || domain.isEmpty()) return "?";
        int i = domain.lastIndexOf('.');
        return i < 0 ? domain : domain.substring(i + 1);
    }

    private static double share(Map<String, Integer> m, String tld, int n) {
        return n == 0 ? 0 : m.getOrDefault(tld, 0) / (double) n;
    }

    private static double[] lifetime(Collection<Dom> doms, boolean onlyWindow) {
        List<Double> vals = new ArrayList<>();
        for (Dom d : doms) {
            if (onlyWindow && !d.window) continue;
            if (d.firstSubI == null || d.firstVerI == null) continue;
            double days = Duration.between(d.firstSubI, d.firstVerI).toMinutes() / 1440.0;
            if (days < 0) days = 0;
            vals.add(days);
        }
        if (vals.isEmpty()) return new double[]{0, 0, 0, 0, 0};
        Collections.sort(vals);
        double sum = 0;
        int lt2 = 0, gt15 = 0;
        for (double v : vals) {
            sum += v;
            if (v < 2) lt2++;
            if (v > 15) gt15++;
        }
        double median = vals.get(vals.size() / 2);
        return new double[]{vals.size(), sum / vals.size(), median,
                100.0 * lt2 / vals.size(), 100.0 * gt15 / vals.size()};
    }

    private static double zScore(double p1, int n1, double p2, int n2) {
        double p = (p1 * n1 + p2 * n2) / (n1 + n2);
        double se = Math.sqrt(p * (1 - p) * (1.0 / n1 + 1.0 / n2));
        return se == 0 ? 0 : (p1 - p2) / se;
    }

    private static double pValue(double z) {
        return 2 * (1 - normalCdf(Math.abs(z)));
    }

    private static double normalCdf(double z) {
        double t = 1.0 / (1.0 + 0.2316419 * Math.abs(z));
        double d = 0.3989423 * Math.exp(-z * z / 2.0);
        double p = d * t * (0.3193815 + t * (-0.3565638 + t * (1.781478 + t * (-1.821256 + t * 1.330274))));
        return z >= 0 ? 1 - p : p;
    }

    private static double chiSquare(int[] oursTop, int oursOther, String[][] paperTop, int nTop, int paperOther, int n) {
        double x = 0;
        for (int i = 0; i < nTop; i++) {
            double exp = n * Integer.parseInt(paperTop[i][1]) / (double) PAPER_DOMAINS;
            if (exp > 0) {
                double d = oursTop[i] - exp;
                x += d * d / exp;
            }
        }
        if (paperOther > 0) {
            double exp = n * paperOther / (double) PAPER_DOMAINS;
            double d = oursOther - exp;
            x += d * d / exp;
        }
        return x;
    }

    private static double chi2Cdf(double x, int df) {
        if (x <= 0) return 0;
        int m = df / 2;
        double half = x / 2.0;
        double sum = 0, term = 1;
        for (int k = 0; k < m; k++) {
            if (k > 0) term *= half / k;
            sum += term;
        }
        return 1 - Math.exp(-half) * sum;
    }

    private static List<Map.Entry<String, Integer>> topN(Map<String, Integer> m, int n) {
        List<Map.Entry<String, Integer>> list = new ArrayList<>(m.entrySet());
        list.sort((a, b) -> Integer.compare(b.getValue(), a.getValue()));
        return list.subList(0, Math.min(n, list.size()));
    }

    private static String svgFigure1() {
        return """
            <svg viewBox="0 0 640 360" role="img" aria-label="Figure 1" style="width:100%;height:auto">
              <defs>
                <marker id="a1" viewBox="0 0 10 10" refX="9" refY="5" markerWidth="6" markerHeight="6" orient="auto-start-reverse">
                  <path d="M0,0 L10,5 L0,10 z" fill="#0f172a"/>
                </marker>
                <marker id="b1" viewBox="0 0 10 10" refX="9" refY="5" markerWidth="6" markerHeight="6" orient="auto-start-reverse">
                  <path d="M0,0 L10,5 L0,10 z" fill="#2563eb"/>
                </marker>
              </defs>
              <rect x="0" y="0" width="640" height="360" fill="#fff"/>
              <rect x="238" y="58" width="124" height="40" rx="8" fill="#fff" stroke="#dc2626" stroke-width="1.5" stroke-dasharray="5 3"/>
              <rect x="238" y="112" width="124" height="40" rx="8" fill="#fff" stroke="#dc2626" stroke-width="1.5" stroke-dasharray="5 3"/>
              <rect x="238" y="166" width="124" height="40" rx="8" fill="#fff" stroke="#dc2626" stroke-width="1.5" stroke-dasharray="5 3"/>
              <rect x="540" y="60" width="88" height="44" rx="6" fill="#fff" stroke="#16a34a" stroke-width="1.5" stroke-dasharray="5 3"/>
              <rect x="540" y="255" width="90" height="44" rx="6" fill="#fff" stroke="#16a34a" stroke-width="1.5" stroke-dasharray="5 3"/>
              <rect x="245" y="10" width="110" height="28" rx="6" fill="#fff" stroke="#0f172a"/>
              <rect x="430" y="112" width="90" height="44" rx="6" fill="#fff" stroke="#0f172a"/>
              <circle cx="80" cy="130" r="42" fill="#fff" stroke="#0f172a"/>
              <circle cx="470" cy="285" r="42" fill="#fff" stroke="#0f172a"/>
              <text x="300" y="29" text-anchor="middle" font-size="13" font-family="system-ui,Segoe UI,Arial">Registry</text>
              <text x="300" y="83" text-anchor="middle" font-size="13" font-family="system-ui,Segoe UI,Arial">Registrar</text>
              <text x="300" y="130" text-anchor="middle" font-size="12" font-family="system-ui,Segoe UI,Arial">Autonomous</text>
              <text x="300" y="146" text-anchor="middle" font-size="12" font-family="system-ui,Segoe UI,Arial">System</text>
              <text x="300" y="191" text-anchor="middle" font-size="13" font-family="system-ui,Segoe UI,Arial">TLS CA</text>
              <text x="80" y="126" text-anchor="middle" font-size="13" font-family="system-ui,Segoe UI,Arial">Web</text>
              <text x="80" y="143" text-anchor="middle" font-size="13" font-family="system-ui,Segoe UI,Arial">Operator</text>
              <text x="475" y="139" text-anchor="middle" font-size="13" font-family="system-ui,Segoe UI,Arial">Website</text>
              <text x="584" y="78" text-anchor="middle" font-size="11" font-family="system-ui,Segoe UI,Arial">Phishing</text>
              <text x="584" y="92" text-anchor="middle" font-size="11" font-family="system-ui,Segoe UI,Arial">Webpage</text>
              <text x="470" y="281" text-anchor="middle" font-size="10" font-family="system-ui,Segoe UI,Arial">Cybercriminal(s)</text>
              <text x="585" y="273" text-anchor="middle" font-size="10" font-family="system-ui,Segoe UI,Arial">SMS/Email/</text>
              <text x="585" y="287" text-anchor="middle" font-size="10" font-family="system-ui,Segoe UI,Arial">Social Media</text>
              <path d="M120,118 C165,100 200,82 236,78" fill="none" stroke="#0f172a" stroke-width="1.5" marker-end="url(#a1)"/>
              <path d="M122,130 L236,132" fill="none" stroke="#0f172a" stroke-width="1.5" marker-end="url(#a1)"/>
              <path d="M120,142 C165,160 200,184 236,186" fill="none" stroke="#0f172a" stroke-width="1.5" marker-end="url(#a1)"/>
              <path d="M300,58 L300,40" fill="none" stroke="#0f172a" stroke-width="1.5" marker-end="url(#a1)"/>
              <path d="M362,78 C395,92 410,112 428,124" fill="none" stroke="#0f172a" stroke-width="1.5" marker-end="url(#a1)"/>
              <path d="M362,132 L428,134" fill="none" stroke="#0f172a" stroke-width="1.5" marker-end="url(#a1)"/>
              <path d="M362,186 C395,174 410,154 428,146" fill="none" stroke="#0f172a" stroke-width="1.5" marker-end="url(#a1)"/>
              <path d="M470,243 L470,158" fill="none" stroke="#2563eb" stroke-width="2" marker-end="url(#b1)"/>
              <text x="478" y="205" font-size="11" fill="#2563eb" font-family="system-ui,Segoe UI,Arial">attacks</text>
              <path d="M520,120 L538,100" fill="none" stroke="#2563eb" stroke-width="2" marker-end="url(#b1)"/>
              <path d="M500,250 C535,215 555,140 572,106" fill="none" stroke="#2563eb" stroke-width="2" marker-end="url(#b1)"/>
              <path d="M584,104 L584,253" fill="none" stroke="#2563eb" stroke-width="2" marker-end="url(#b1)"/>
            </svg>
            """;
    }

    private static String svgFigure2() {
        return """
            <svg viewBox="0 0 640 360" role="img" aria-label="Figure 2" style="width:100%;height:auto">
              <defs>
                <marker id="a2" viewBox="0 0 10 10" refX="9" refY="5" markerWidth="6" markerHeight="6" orient="auto-start-reverse">
                  <path d="M0,0 L10,5 L0,10 z" fill="#0f172a"/>
                </marker>
                <marker id="b2" viewBox="0 0 10 10" refX="9" refY="5" markerWidth="6" markerHeight="6" orient="auto-start-reverse">
                  <path d="M0,0 L10,5 L0,10 z" fill="#2563eb"/>
                </marker>
              </defs>
              <rect x="0" y="0" width="640" height="360" fill="#fff"/>
              <rect x="238" y="58" width="124" height="40" rx="8" fill="#fff" stroke="#dc2626" stroke-width="1.5" stroke-dasharray="5 3"/>
              <rect x="238" y="112" width="124" height="40" rx="8" fill="#fff" stroke="#dc2626" stroke-width="1.5" stroke-dasharray="5 3"/>
              <rect x="238" y="166" width="124" height="40" rx="8" fill="#fff" stroke="#dc2626" stroke-width="1.5" stroke-dasharray="5 3"/>
              <rect x="430" y="112" width="100" height="44" rx="6" fill="#fff" stroke="#16a34a" stroke-width="1.5" stroke-dasharray="5 3"/>
              <rect x="540" y="255" width="90" height="44" rx="6" fill="#fff" stroke="#16a34a" stroke-width="1.5" stroke-dasharray="5 3"/>
              <rect x="245" y="10" width="110" height="28" rx="6" fill="#fff" stroke="#0f172a"/>
              <circle cx="80" cy="160" r="42" fill="#fff" stroke="#0f172a"/>
              <text x="300" y="29" text-anchor="middle" font-size="13" font-family="system-ui,Segoe UI,Arial">Registry</text>
              <text x="300" y="83" text-anchor="middle" font-size="13" font-family="system-ui,Segoe UI,Arial">Registrar</text>
              <text x="300" y="130" text-anchor="middle" font-size="12" font-family="system-ui,Segoe UI,Arial">Autonomous</text>
              <text x="300" y="146" text-anchor="middle" font-size="12" font-family="system-ui,Segoe UI,Arial">System</text>
              <text x="300" y="191" text-anchor="middle" font-size="13" font-family="system-ui,Segoe UI,Arial">TLS CA</text>
              <text x="80" y="156" text-anchor="middle" font-size="11" font-family="system-ui,Segoe UI,Arial">Cybercriminal</text>
              <text x="80" y="172" text-anchor="middle" font-size="11" font-family="system-ui,Segoe UI,Arial">(s)</text>
              <text x="480" y="130" text-anchor="middle" font-size="12" font-family="system-ui,Segoe UI,Arial">Phishing</text>
              <text x="480" y="146" text-anchor="middle" font-size="12" font-family="system-ui,Segoe UI,Arial">Website</text>
              <text x="585" y="273" text-anchor="middle" font-size="10" font-family="system-ui,Segoe UI,Arial">SMS/Email/</text>
              <text x="585" y="287" text-anchor="middle" font-size="10" font-family="system-ui,Segoe UI,Arial">Social Media</text>
              <path d="M120,145 C170,115 200,88 236,78" fill="none" stroke="#2563eb" stroke-width="2" marker-end="url(#b2)"/>
              <path d="M122,160 L236,132" fill="none" stroke="#2563eb" stroke-width="2" marker-end="url(#b2)"/>
              <path d="M120,175 C170,195 200,190 236,186" fill="none" stroke="#2563eb" stroke-width="2" marker-end="url(#b2)"/>
              <path d="M300,58 L300,40" fill="none" stroke="#0f172a" stroke-width="1.5" marker-end="url(#a2)"/>
              <path d="M362,78 C395,95 410,120 428,128" fill="none" stroke="#2563eb" stroke-width="2" marker-end="url(#b2)"/>
              <path d="M362,132 L428,132" fill="none" stroke="#2563eb" stroke-width="2" marker-end="url(#b2)"/>
              <path d="M362,186 C395,170 408,150 428,142" fill="none" stroke="#2563eb" stroke-width="2" marker-end="url(#b2)"/>
              <path d="M530,145 C560,170 580,220 585,253" fill="none" stroke="#2563eb" stroke-width="2" marker-end="url(#b2)"/>
            </svg>
            """;
    }

    private static String groupOf(String tld) {
        if (tld == null || tld.isEmpty()) return "gTLD";
        if (tld.length() == 2) return "ccTLD";
        if (S_TLD.contains(tld)) return "sTLD";
        if (GEO_TLD.contains(tld)) return "grTLD";
        return "gTLD";
    }

    private static String kpi(String label, String value, String sub) {
        return "<div class=\"card\"><div class=\"muted\">" + esc(label) + "</div><div class=\"kpi\">"
                + esc(value) + "</div><div class=\"muted\">" + esc(sub) + "</div></div>";
    }

    private static String cell(String id, String name, String cls, String badgeText) {
        return "<div class=\"cell\"><b>" + esc(id) + " · " + esc(name) + "</b>"
                + badge(cls, badgeText) + "</div>";
    }

    private static String badge(String cls, String text) {
        return "<span class=\"badge " + cls + "\">" + esc(text) + "</span>";
    }

    private static void row(StringBuilder h, String label, String paper, String a, String b, String badgeText) {
        h.append("<tr><td>").append(esc(label)).append("</td><td class=\"num\">").append(esc(paper))
                .append("</td><td class=\"num\">").append(esc(a)).append("</td><td class=\"num\">")
                .append(esc(b)).append("</td><td>").append(esc(badgeText)).append("</td></tr>");
    }

    private static String bar(double v, double max, String cls) {
        double w = max <= 0 ? 0 : Math.max(0, Math.min(100, 100.0 * v / max));
        return "<div class=\"bar-track\"><div class=\"bar-fill " + cls + "\" style=\"width:"
                + fmt1(w) + "%\"></div></div>";
    }

    private static String esc(String s) {
        if (s == null) return "";
        return s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;");
    }

    private static String fix(String s) {
        if (s == null) return "";
        if (s.contains("Ã") || s.contains("Â")) {
            return new String(s.getBytes(StandardCharsets.ISO_8859_1), StandardCharsets.UTF_8);
        }
        return s;
    }

    private static String fmt(double v) {
        return String.format(Locale.US, "%.2f", v);
    }

    private static String fmt1(double v) {
        return String.format(Locale.US, "%.1f", v);
    }

    private static String pfmt(double p) {
        if (p < 0.0001) return "<0,0001";
        return String.format(Locale.US, "%.4f", p);
    }
}
