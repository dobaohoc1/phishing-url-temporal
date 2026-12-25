package phishing;

/** Diem vao CLI: build-data | eda | train | evaluate | error-analysis | charts | inspect-weights | test. */
public final class Main {

    public static void main(String[] args) throws Exception {
        if (args.length == 0) {
            usage();
            return;
        }
        String cmd = args[0];
        switch (cmd) {
            case "build-data":
                new DataBuilder().run(
                        args.length > 1 ? args[1] : "data/raw",
                        args.length > 2 ? args[2] : "data/processed");
                break;
            case "eda":
                new Eda().run(args.length > 1 ? args[1] : "data/processed/dataset.csv");
                break;
            case "train": {
                String cfg = args.length > 1 ? args[1] : "configs/baseline.properties";
                Integer seed = args.length > 2 ? Integer.parseInt(args[2]) : null;
                String out = null;
                if (seed != null && out == null) {
                    // khi override seed, tu dong doi thu muc output de khong ghi de
                    java.util.Properties p = new java.util.Properties();
                    try (java.io.InputStream in = new java.io.FileInputStream(cfg)) { p.load(in); }
                    out = p.getProperty("output", "runs/exp") + "_s" + seed;
                }
                new Trainer().run(cfg, seed, out);
                break;
            }
            case "evaluate":
                new Evaluator().run();
                break;
            case "error-analysis":
                new ErrorAnalysis().run(
                        args.length > 1 ? args[1] : "runs/lexical_variant",
                        args.length > 2 ? Integer.parseInt(args[2]) : 10);
                break;
            case "paper-repro":
                new PaperRepro().run(args.length > 1 ? args[1] : "data/processed/dataset.csv");
                break;
            case "paper-compare":
                new PaperCompare().run(args.length > 1 ? args[1] : "data/raw/phishtank.csv");
                break;
            case "charts":
                new Charts().run();
                break;
            case "inspect-weights":
                new InspectWeights().run();
                break;
            case "test":
                Tests.runAll();
                break;
            case "all":
                runAll();
                break;
            default:
                usage();
        }
    }

    /** Chay toan bo pipeline trong 1 lenh: test -> build-data -> eda -> 9 runs -> evaluate -> charts -> error-analysis -> paper-repro -> inspect-weights. */
    private static void runAll() throws Exception {
        String[] cfgs = {"configs/baseline.properties", "configs/variant.properties", "configs/advanced.properties"};
        int[] seeds = {42, 7, 123};

        System.out.println("==== [1/9] UNIT TESTS ====");
        Tests.runAll();
        System.out.println("\n==== [2/9] BUILD DATA ====");
        new DataBuilder().run("data/raw", "data/processed");
        System.out.println("\n==== [3/9] EDA ====");
        new Eda().run("data/processed/dataset.csv");
        System.out.println("\n==== [4/9] TRAIN (3 model x 3 seed) ====");
        for (int s : seeds) {
            for (String cfg : cfgs) {
                Integer seed = (s == 42) ? null : s;
                String out = null;
                if (seed != null) {
                    java.util.Properties p = new java.util.Properties();
                    try (java.io.InputStream in = new java.io.FileInputStream(cfg)) { p.load(in); }
                    out = p.getProperty("output", "runs/exp") + "_s" + seed;
                }
                System.out.printf("-- train %s seed=%d --%n", cfg, s);
                new Trainer().run(cfg, seed, out);
            }
        }
        System.out.println("\n==== [5/9] EVALUATE ====");
        new Evaluator().run();
        System.out.println("\n==== [6/9] CHARTS ====");
        new Charts().run();
        System.out.println("\n==== [7/9] ERROR ANALYSIS ====");
        new ErrorAnalysis().run("runs/advanced", 8);
        System.out.println("\n==== [8/9] PAPER REPRO ====");
        new PaperRepro().run("data/processed/dataset.csv");
        System.out.println("\n==== [9/9] INSPECT WEIGHTS ====");
        new InspectWeights().run();
        System.out.println("\n==== HOAN TAT ====");
        System.out.println("Dashboard: mo reports/charts.html bang trinh duyet (1 trang, offline).");
        System.out.println("Chi tiet: reports/{metrics,error_analysis,paper_repro}.md, docs/{ban_dich_tyag020,phieu_tai_lap}.md");
    }

    private static void usage() {
        System.out.println("Cach dung: java -cp java/out phishing.Main <lenh>");
        System.out.println("  all                            Chay TOAN BO pipeline (test, data, 9 runs, evaluate, charts)");
        System.out.println("  build-data [rawDir] [outDir]   Ghep PhishTank + Tranco -> dataset.csv + manifest");
        System.out.println("  eda [datasetPath]              Thong ke tong quan du lieu");
        System.out.println("  train <config> [seed]          Huan luyen (baseline | lexical | ensemble)");
        System.out.println("  evaluate                       Bang tong hop + drift");
        System.out.println("  error-analysis [runDir] [k]    Top FP/FN -> reports/error_analysis.md");
        System.out.println("  paper-repro [datasetPath]      Tai lap thong ke paper -> reports/paper_repro.md");
        System.out.println("  paper-compare [phishtankPath]  Track A+B -> tailapbaibao/reports/03_bang_so_sanh.md");
        System.out.println("  charts                         Bieu do -> reports/charts.html");
        System.out.println("  inspect-weights                Trong so model lexical hoc duoc");
        System.out.println("  test                           Unit tests (dedup, split, features)");
    }
}
