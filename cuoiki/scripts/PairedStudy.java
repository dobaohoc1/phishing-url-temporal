import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.stream.*;
import static java.nio.charset.StandardCharsets.UTF_8;

/** So sánh theo cặp. Lấy lại mẫu theo tên miền, dùng cùng trọng số cho mọi mô hình và seed. */
public class PairedStudy {
    static final Path BASE=Path.of("cuoiki");
    static final int[] SEEDS={42,7,123};
    static final int B=2000;
    static final String[] METRICS={"ap","recall_1","recall_01","locked_recall","locked_fpr"};
    static final class Data {
        final Map<String,Integer> groups=new LinkedHashMap<>();
        final List<String> ids=new ArrayList<>();
        int[] domain, label;
        int size;
        Data(List<String[]> rows){
            size=rows.size(); domain=new int[size]; label=new int[size];
            Set<String> seen=new HashSet<>();
            for(int i=0;i<size;i++){
                var row=rows.get(i);
                domain[i]=groups.computeIfAbsent(row[1],s->groups.size());
                label[i]=Integer.parseInt(row[2]);
                if(!seen.add(row[0]) || label[i]<0 || label[i]>1)throw new IllegalArgumentException("Invalid label or duplicate row");
                ids.add(String.join(",",row[0],row[1],row[2]));
            }
        }
    }
    static final class Ranking {
        final int[] dom,y;
        final boolean[] end,positive;
        Ranking(Data data,List<String[]> rows){
            int n=data.size;
            if(rows.size()!=n)throw new IllegalArgumentException("Size mismatch");
            dom=new int[n]; y=new int[n];end=new boolean[n];positive=new boolean[n];
            double[] p=new double[n];
            for(int i=0;i<n;i++){
                var r=rows.get(i);
                if(!data.ids.get(i).equals(String.join(",",r[0],r[1],r[2])))throw new IllegalArgumentException("Sample mismatch "+i);
                p[i]=Double.parseDouble(r[3]);
                if(!Double.isFinite(p[i]) || p[i]<0 || p[i]>1 || !Set.of("0","1").contains(r[4]))throw new IllegalArgumentException("Bad score");
            }
            int[] ix=IntStream.range(0,n).boxed().sorted((a,b)->Double.compare(p[b],p[a])).mapToInt(i->i).toArray();
            for(int i=0;i<n;i++){
                int j=ix[i];dom[i]=data.domain[j];y[i]=data.label[j];
                positive[i]=rows.get(j)[4].equals("1");
                end[i]=i+1==n || p[j]!=p[ix[i+1]];
            }
        }
        void add(double[] dst,int[] w,int pos,int neg){
            int tp=0,fp=0,last=0,ltp=0,lfp=0,r1=0,r01=0; double ap=0;
            for(int i=0;i<dom.length;i++){
                int weight=w[dom[i]];
                if(y[i]==1){tp+=weight;if(positive[i])ltp+=weight;}
                else {fp+=weight;if(positive[i])lfp+=weight;}
                if(end[i]){
                    if(tp>last)ap+=(double)(tp-last)*tp/(tp+fp);
                    last=tp;
                    if(fp*100<=neg)r1=tp;
                    if(fp*1000<=neg)r01=tp;
                }
            }
            dst[0]+=ap/pos; dst[1]+=(double)r1/pos; dst[2]+=(double)r01/pos;
            dst[3]+=(double)ltp/pos; dst[4]+=(double)lfp/neg;
        }
    }
    static List<String[]> read(Path f)throws IOException {
        try(var lines=Files.lines(f,UTF_8)){return lines.skip(1).map(s->s.split(",",-1)).toList();}
    }
    static void run(String prefix,String[] models,String cohort)throws Exception {
        Data d=null;
        Ranking[][] ranks=new Ranking[models.length][SEEDS.length];
        for(int m=0;m<models.length;m++)for(int s=0;s<SEEDS.length;s++){
            var path=BASE.resolve((prefix.equals("archive")?".build/":"runs/")+prefix+"_"+models[m]+"_s"+SEEDS[s]+"/"+cohort+"_predictions.csv");
            var rows=read(path);
            if(d==null)d=new Data(rows);
            ranks[m][s]=new Ranking(d,rows);
        }
        final Data data=Objects.requireNonNull(d);
        double[][][] result=new double[B+1][models.length][METRICS.length];
        IntStream.rangeClosed(0,B).parallel().forEach(b->{
            int[] w=new int[data.groups.size()];
            if(b==0)Arrays.fill(w,1);
            else {
                var random=new SplittableRandom(42L+b*1000003L);
                for(int i=0;i<w.length;i++)w[random.nextInt(w.length)]++;
            }
            int pos=0,neg=0;
            for(int i=0;i<data.size;i++)if(data.label[i]==1)pos+=w[data.domain[i]];else neg+=w[data.domain[i]];
            if(pos*neg==0)throw new IllegalStateException("One class");
            for(int m=0;m<models.length;m++){
                double[] dst=result[b][m];
                for(Ranking r:ranks[m])r.add(dst,w,pos,neg);
                for(int k=0;k<dst.length;k++)dst[k]/=SEEDS.length;
            }
        });
        Path output=BASE.resolve("reports/"+prefix+"_"+cohort+"_ci.csv");
        try(var out=Files.newBufferedWriter(output,UTF_8)){
            out.write("reference,other,metric,reference_mean,other_mean,delta,lo95,hi95,lo_family,hi_family,domains,n,replicates\n");
            int family=Math.max(1,models.length-1);
            for(int m=1;m<models.length;m++)for(int k=0;k<METRICS.length;k++){
                double[] a=new double[B];
                for(int b=1;b<=B;b++)a[b-1]=result[b][0][k]-result[b][m][k];
                Arrays.sort(a);
                int j=(int)Math.floor(B*.025/family);
                double u=result[0][0][k],v=result[0][m][k];
                out.write(String.format(Locale.ROOT,"%s,%s,%s,%.10f,%.10f,%.10f,%.10f,%.10f,%.10f,%.10f,%d,%d,%d%n",
                      models[0],models[m],METRICS[k],u,v,u-v,a[49],a[1950],a[Math.max(0,j-1)],a[Math.min(B-1,B-j)],data.groups.size(),data.size,B));
            }
        }
        System.out.println(output+" n="+data.size+" domains="+data.groups.size());
    }
    public static void main(String[] args)throws Exception{
        String prefix=args.length>0?args[0]:"bench";
        if(prefix.equals("archive"))args=new String[]{"archive","hybrid,cnn_bilstm,bilstm,patch_transformer,charcnn,transformer,lexical,kernel5,no_attention,no_lexical,focal","test"};
        String[] models=(args.length>1?args[1]:"hybrid,mlp,tcn,tara,urlmlm").split(",");
        if(!prefix.matches("[a-z0-9_]+")||!Arrays.stream(models).allMatch(m->m.matches("[a-z0-9_]+"))) throw new IllegalArgumentException();
        for(String cohort:(args.length>2?args[2]:"test,external").split(",")){
            if(!List.of("test","external").contains(cohort))throw new IllegalArgumentException();
            run(prefix,models,cohort);
        }
    }
}
