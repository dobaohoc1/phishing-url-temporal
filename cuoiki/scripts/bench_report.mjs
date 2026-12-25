import {createHash} from 'node:crypto'
import {readFileSync,writeFileSync} from 'node:fs'
import {splitData,project,csv,sha256,ranking} from './local_data.mjs'
const file=f=>project+f, read=f=>JSON.parse(readFileSync(file(f),'utf8'))
const save=(f,s)=>writeFileSync(file('reports/'+f),s)
const cfg=read('configs/bench.json'), meta=read('reports/bench_manifest.json')
const cpu=read('reports/bench_cpu.json')
const {test}=splitData()
const root=test.map(t=>/^https:\/\/[^/?#]+\/?$/i.test(t.url))
const names={hybrid:'Hybrid',mlp:'MLP',tcn:'TCN–Attention',tara:'TARA điều chỉnh',urlmlm:'Transformer MLM'}
const models=cfg.models
const hash=x=>createHash('sha256').update(x).digest('hex').slice(0,24)
const mean=a=>a.reduce((s,x)=>s+x,0)/a.length
const stats=a=>({avg:mean(a),sd:Math.sqrt(a.reduce((s,x)=>s+(x-mean(a))**2,0)/(a.length-1))})
const data={}, ci={}, reports={}
function assert(v,why){if(!v)throw Error(why)}
for(const cohort of ['test','external']){
 ci[cohort]=csv(file('reports/bench_'+cohort+'_ci.csv'))
 assert(ci[cohort].length===(models.length-1)*5,'Missing paired comparisons')
}
const ids=test.map(t=>hash(t.url))
const rows=['model,seed,cohort,ap,auroc,r1,r01,precision,recall,f1,fpr,tp,fp,fn,tn']
for(const m of models){
 const runs=cfg.seeds.map(seed=>{
   const tag='bench_'+m+'_s'+seed, folder='runs/'+tag+'/'
   const r=read(folder+'metrics.json'), c=cpu.results[tag]
   assert(r.meta.config_sha256===sha256(file('configs/bench.json'))&&r.meta.data_sha256===sha256(file('data/processed/dataset.csv'))&&r.meta.overlap===0&&r.meta.seed===seed&&r.meta.model===m,tag)
   for(const [f,h] of Object.entries(r.meta.code_sha256))assert(h===sha256(file(f)),f)
   assert(sha256(file(folder+'model.pt'))===c.checkpoint_sha256&&c.checkpoint_sha256===r.meta.checkpoint_sha256,'CPU checkpoint mismatch')
   assert(r.lock.locked_fpr<=cfg.fpr && r.paired_root.flips===0,tag+' calibration or slash')
   for(const cohort of ['test','external']){
     const t=r[cohort],p=file(folder+cohort+'_predictions.csv')
     assert(sha256(p)===r.meta.predictions_sha256[cohort],tag)
     const records=csv(p)
     assert(records.length===meta.sets[cohort].n,tag+' row count')
     for(const [i,z] of records.entries())assert((cohort!=='test'||(ids[i]===z.id&&Number(z.label)===test[i].label))&&Number(z.decision)===Number(+z.prob>=r.meta.threshold),tag+' ordering')
     const rank=ranking(records.map(x=>+x.label),records.map(x=>+x.prob))
     assert(Math.abs(rank.ap-t.auprc)<1e-7&&Math.abs(rank.recallAt1-t.r_at_1fpr)<1e-7,tag+' rank')
     if(cohort==='test'){
       const sub=records.filter((_,i)=>root[i]),a=ranking(sub.map(r=>+r.label),sub.map(r=>+r.prob))
       r.root={ap:a.ap,recall:a.recallAt1,n:sub.length,pos:sub.filter(x=>x.label==='1').length}
     }
     rows.push([m,seed,cohort,...['auprc','auroc','r_at_1fpr','r_at_01fpr','precision','recall','f1','locked_fpr','tp','fp','fn','tn'].map(k=>t[k])].join(','))
   }
   return {...r,cpu:c}
 })
 reports[m]=runs
 const d=data[m]={}
 for(const k of ['test','external','secondary_control']){
  d[k]={}
  for(const field of ['auprc','auroc','r_at_1fpr','r_at_01fpr','precision','recall','f1','locked_fpr','tp','fp','fn','tn']){
   d[k][field]=stats(runs.map(r=>r[k][field]))
  }
  if(k!=='secondary_control'&&m!=='hybrid'){
   const a=ci[k].find(r=>r.other===m&&r.metric==='ap')
   assert(Math.abs(+a.other_mean-d[k].auprc.avg)<1e-7 && Math.abs(+a.reference_mean-data.hybrid[k].auprc.avg)<1e-7,'bootstrap data stale')
  }
 }
 for(const [k,fn] of Object.entries({slash:r=>r.slash.fpr,stress:r=>r.stress.fpr,reserve:r=>r.reserve.fpr,
   flips:r=>r.paired_root.flips,rootR:r=>r.root.recall,rootAP:r=>r.root.ap,train:r=>r.meta.training_seconds,
   single:r=>r.cpu.single.p50_ms,p95:r=>r.cpu.single.p95_ms,batch:r=>r.cpu.batch256.p50_ms,
   kb:r=>r.meta.model_bytes/1024,infer:r=>r.meta.us_per_url,params:r=>r.meta.params,
   changes:r=>r.cpu.decision_changes})){
    d[k]=stats(runs.map(fn))
 }
}
const roots=reports.hybrid[0].root
const controls=cfg.seeds.map(seed=>{
 const folder='runs/bench_host_s'+seed+'/'
 const r=read(folder+'metrics.json')
 assert(r.meta.seed===seed&&r.meta.control==='hostname only'&&r.meta.data_sha256===meta.data_sha256,'host control')
 for(const [f,h] of Object.entries(r.meta.code_sha256))assert(h===sha256(file(f)),f)
 assert(r.meta.checkpoint_sha256===sha256(file(folder+'model.pt')),'host checkpoint')
 for(const k of ['test','external']){
   const records=csv(file(folder+k+'_predictions.csv'))
   const reference=csv(file('runs/bench_hybrid_s'+seed+'/'+k+'_predictions.csv'))
   assert(r.meta.predictions_sha256[k]===sha256(file(folder+k+'_predictions.csv')),'host predictions')
   const rank=ranking(records.map(z=>+z.label),records.map(z=>+z.prob))
   assert(Math.abs(rank.ap-r[k].auprc)<1e-7&&Math.abs(rank.recallAt1-r[k].r_at_1fpr)<1e-7,'host scores')
   assert(records.length===reference.length && records.every((p,i)=>p.id===reference[i].id&&p.label===reference[i].label&&p.domain===reference[i].domain),'host control pairing')
 }
 for(const cohort of ['test','external']){
   const t=r[cohort]
   rows.push(['host',seed,cohort,...['auprc','auroc','r_at_1fpr','r_at_01fpr','precision','recall','f1','locked_fpr','tp','fp','fn','tn'].map(k=>t[k])].join(','))
 }
 return r
})
const host={ap:stats(controls.map(x=>x.test.auprc)),recall:stats(controls.map(x=>x.test.r_at_1fpr)),
 externalAP:stats(controls.map(x=>x.external.auprc)),externalRecall:stats(controls.map(x=>x.external.recall)),
 fpr:stats(controls.map(x=>x.external.locked_fpr)),stress:stats(controls.map(x=>x.stress.fpr))}
const out={names,models,meta,data,ci,roots,cpu:cpu.cpu,host}
save('bench_results.json',JSON.stringify(out,null,2))
save('bench_results.csv',rows.join('\n')+'\n')
const n=(x,k=4)=>Number(x).toFixed(k).replace('.',','), pct=x=>n(100*x,2)+'%', fmt=(x,k=4)=>n(x.avg,k)+' ± '+n(x.sd,k)
const table=(header,body)=>['| '+header.join(' | ')+' |','|'+header.map(()=>':---').join('|')+'|',...body.map(a=>'| '+a.join(' | ')+' |')].join('\n')
const method=(hdr,f)=>table(['Mô hình',...hdr],models.map(m=>[names[m],...f(data[m],m)]))
const score=k=>method(['AUPRC','AUROC','R@1%','R@0,1%','F1','FPR khóa'],d=>['auprc','auroc','r_at_1fpr','r_at_01fpr','f1','locked_fpr'].map(x=>fmt(d[k][x])))
const deltas=k=>table(['Hybrid trừ đối chứng','Δ AUPRC','CI 95%','CI hiệu chỉnh 4 cặp'],ci[k].filter(a=>a.metric==='ap').map(a=>[names[a.other],n(a.delta,5),n(a.lo95,5)+' đến '+n(a.hi95,5),n(a.lo_family,5)+' đến '+n(a.hi_family,5)]))
const h=data.hybrid
const a=ci.test.find(x=>x.other==='tcn'&&x.metric==='ap')
const compare=+a.lo_family>0?'cao hơn':+a.hi_family<0?'thấp hơn':'chưa đủ chứng cứ để phân biệt với'
const pair=(k,metric)=>ci[k].find(r=>r.other==='tcn'&&r.metric===metric)
const statements=[
'# Năm thực nghiệm bổ sung về phân loại phishing URL',
'## Kết luận cho buổi bảo vệ',
'Trên tập test theo thời gian, Hybrid đạt AUPRC '+fmt(h.test.auprc)+'. Theo khoảng tin cậy đã hiệu chỉnh, AUPRC của Hybrid '+compare+' TCN–Attention triển khai trong đồ án. Mức chênh lệch là '+n(+a.delta*100,3)+' điểm phần trăm. Kết luận chỉ áp dụng cho các lần huấn luyện và dữ liệu đã đo.',
'Bộ dữ liệu, cấu hình và bài toán của [tyag020](https://doi.org/10.1093/cybsec/tyag020) khác phép thử dưới đây. Tỷ lệ VirusTotal đánh dấu trên CDA không phải điểm của mô hình phân loại URL. Chưa thể kết luận vượt bài gốc hoặc đạt tương đương trên PhreshPhish.',
'## 1. Đối chứng từ nghiên cứu đã công bố',
'Các phiên bản đều có điều chỉnh. Dùng chung ba seed 42, 7, 123, ba epoch phân loại, AdamW, cỡ lô 256, BCE có trọng số và tối đa 200 ký tự. Chọn epoch theo AUPRC trên phần đầu validation. Các bước tiền huấn luyện riêng được tính vào chi phí.',
table(['Mô hình','Cách triển khai'],[
 ['Hybrid','CNN kernel 3, 5, 7, BiLSTM hai chiều, attention và 20 đặc trưng lexical. Huấn luyện lại với chuẩn hóa và tăng cường dữ liệu.'],
 ['MLP','Theo [Glazyrina và cs.](https://doi.org/10.3390/technologies14110766), mạng 110–96–96–1 dùng SiLU và dropout 0,1. Thay bộ thuộc tính bằng 55 đặc trưng cục bộ và 55 cờ thiếu, đều bằng 0 do các đặc trưng tính được.'],
 ['TCN–Attention','Theo [Alorvor và Dadkhah](https://doi.org/10.3390/electronics14183746), embedding 64, 4 khối residual với 2 tích chập nhân 3, dilation 1, 2, 4, 8 và attention pooling. Số khối và ngân sách huấn luyện là lựa chọn cục bộ.'],
 ['TARA điều chỉnh','Theo [Glazyrina và cs.](https://doi.org/10.3390/technologies14110766), 25% đầu tập train làm nguồn, đóng băng encoder sau 3 epoch. Phần sau loại các domain nguồn. Tăng trọng số 5 cho 1% mẫu hợp lệ khó theo 3 cửa sổ thời gian nối tiếp. Dùng 64 cây đối xứng tự cài thay CatBoost. Transformer một lớp nhận token ngữ cảnh. Chuẩn hóa theo phân vị 95% và 99,5%, bảo toàn thứ hạng vùng đuôi theo công thức 31. Mỗi seed chạy riêng.'],
 ['Transformer MLM','Lấy ý tưởng dự đoán token bị che từ [URLTran](https://doi.org/10.1109/MILCOM52596.2021.9653028). Một epoch che 15% ký tự của train, sau đó tinh chỉnh Transformer nhỏ hai lớp, bốn đầu, kích thước 48. Không sử dụng trọng số BERT của tác giả.']]),
'## 2. So sánh trên cùng tập kiểm thử',
'Chỉ dùng dữ liệu PhishTank và Tranco lưu cục bộ. Bộ đánh giá chung của đồ án thay cho PhreshPhish, GramBeddings và CDA do giới hạn nguồn dữ liệu. Danh sách hậu tố dùng quy tắc eTLD+1 rút gọn. Thời điểm Tranco được mô phỏng. Sau khử trùng URL và cặp tên miền–đường dẫn, loại '+meta.dedup_removed+' dòng trùng và '+meta.group_dropped+' dòng lặp tên miền giữa các tập chính. Thêm '+meta.augmented+' đường dẫn mẫu vào URL gốc Tranco chỉ trong train. Cả năm phương pháp dùng chung dữ liệu đã tăng cường. Không có domain chung giữa các tập theo quy tắc trên.',
table(['Phần','URL','Phishing','Domain'],Object.entries(meta.sets).map(([key,s])=>[key,s.n,s.pos,s.domains])),
'Validation gồm 13.968 URL trước khi chia tiếp theo thời gian. Loại '+meta.valid_dropped+' dòng trùng domain giữa các phần. Phần select chọn checkpoint và chuẩn hóa điểm nhánh TARA, cal khớp Platt, lock chọn ngưỡng cho FPR tối đa 1%. Không tinh chỉnh trên test. Mốc tải và checksum trong [manifest](bench_manifest.json).',
'### Test chính, 14.145 URL',
score('test'),
'### Phân loại tại ngưỡng đã khóa trên test',
method(['Precision','Recall','TP','FP','FN','TN'],d=>['precision','recall','tp','fp','fn','tn'].map((x,i)=>fmt(d.test[x],i<2?4:1))),
'Số lượng là trung bình và độ lệch chuẩn qua ba seed. TP và FN là số URL phishing được nhận diện và bị bỏ sót. FP và TN là số URL hợp lệ bị báo nhầm và được nhận diện đúng. [Số đếm từng lần chạy](bench_results.csv).',
'So với Hybrid ban đầu (AUPRC 0,9867), bản mới đạt '+n(h.test.auprc.avg)+' trên cùng test. Bản mới đã sửa tính nhất quán với dấu gạch chéo, đồng thời thay đổi cách tăng cường tập train và hiệu chuẩn. Điểm AUPRC trên test giảm, nên không thể nói bản mới cải thiện mọi chỉ số.',
'### Snapshot 07/12/2026, 2.021 URL phishing và 7.682 URL Tranco',
score('external'),
'AUPRC được tính bằng Average Precision (AP), gộp các điểm đồng hạng. Bảng ghi trung bình ± độ lệch chuẩn mẫu của ba seed. R@1% và R@0,1% lấy trên ROC theo ngưỡng cho phép tối đa 1% và 0,1% dương tính giả, gộp các điểm đồng hạng. F1 và FPR khóa dùng đúng ngưỡng từ validation. Bộ ngoài đã từng dùng để phát hiện lỗi định dạng, nên đây là kiểm thử hồi quy trên dữ liệu khác thời điểm. Không xem đây là tập đánh giá mù mới.',
'## 3. Kiểm định và ablation',
'Bootstrap ghép cặp 2.000 lần trên cụm domain. Mỗi lượt dùng cùng trọng số cụm cho tất cả mô hình và seed, tính chênh lệch trung bình ba seed. CI hiệu chỉnh dùng Bonferroni trong từng nhóm bốn đối chứng của mỗi chỉ số và tập. Các khoảng có điều kiện trên checkpoint đã học. Không xem khoảng chứa 0 là bằng chứng tương đương.',
'### Test chính',deltas('test'),'### Snapshot ngoài',deltas('external'),
table(['Hybrid trừ TCN–Attention','Δ điểm %','CI hiệu chỉnh (điểm %)'],['test','external'].flatMap(k=>['recall_1','recall_01','locked_recall','locked_fpr'].map((m,i)=>{
 const r=pair(k,m)
 return [(k==='test'?'Test':'Tháng 12')+' · '+['R@1%','R@0,1%','Recall khóa','FPR khóa'][i],n(+r.delta*100,3),n(+r.lo_family*100,3)+' đến '+n(+r.hi_family*100,3)]
}))),
'FPR thấp hơn là tốt hơn. Các khoảng chỉ hiệu chỉnh cho bốn cặp trong từng hàng chỉ số. AUPRC cao hơn không đảm bảo recall cao hơn tại một giới hạn báo nhầm cụ thể.',
'Đánh giá lại 33 run trước đây từ CSV. Phân tích này độc lập với ma trận huấn luyện mới. Dùng 10 đối chứng cho mỗi chỉ số ở nhóm cũ.',
table(['Hybrid cũ trừ biến thể','Δ AUPRC','CI hiệu chỉnh'],csv(file('reports/archive_test_ci.csv')).filter(z=>z.metric==='ap'&&['kernel5','no_attention','no_lexical','focal'].includes(z.other)).map(z=>[z.other,n(z.delta,5),n(z.lo_family,5)+' đến '+n(z.hi_family,5)])),
'## 4. Độ bền với cách viết URL',
'Quy tắc chung thêm dấu / vào URL HTTP(S) có đường dẫn rỗng trước query hoặc fragment. Không cắt đường dẫn khác. Kiểm tra cùng 7.682 địa chỉ Tranco với và không có dấu cuối. Cột đường dẫn giả lập thêm /support/guide, không gán đây là URL đã xác minh. Cột dự phòng dùng 10.000 domain khác sau hạng 60.000 và chỉ đánh giá báo động giả.',
method(['FPR có /','FPR thiếu /','Số nhãn đổi','FPR đường dẫn giả lập','FPR Tranco dự phòng'],d=>[pct(d.external.locked_fpr.avg),pct(d.slash.avg),n(d.flips.avg,0),pct(d.stress.avg),pct(d.reserve.avg)]),
'Đối chứng định dạng trên test chính chỉ giữ '+roots.n+' URL HTTPS gốc, trong đó có '+roots.pos+' phishing. Recall đo ở cùng giới hạn FPR giúp kiểm tra khả năng phát hiện khi cả hai lớp có hình thức tương tự.',
method(['R@1% toàn test','R@1% chỉ HTTPS gốc'],d=>[pct(d.test.r_at_1fpr.avg),pct(d.rootR.avg)]),
'### Đối chứng bổ sung chỉ dùng tên máy chủ',
'Ba lần chạy thăm dò tiếp theo bỏ giao thức, đường dẫn, truy vấn và fragment bằng cách đưa mọi URL về dạng https://hostname/. Giữ nguyên phân hoạch, từng nhãn và kiến trúc Hybrid. Biến thể này không cần tăng cường đường dẫn. Phép thử được đề xuất sau khi nhận thấy độ nhạy với đường dẫn ở seed 42. Không dùng kết quả này để chọn lại mô hình chính.',
table(['Biến thể','AUPRC test','R@1% test','AUPRC ngoài','Recall khóa ngoài','FPR ngoài','FPR đường dẫn giả lập'],[
 ['Hybrid đủ URL',fmt(h.test.auprc),pct(h.test.r_at_1fpr.avg),fmt(h.external.auprc),pct(h.external.recall.avg),pct(h.external.locked_fpr.avg),pct(h.stress.avg)],
 ['Hybrid chỉ hostname',fmt(host.ap),pct(host.recall.avg),fmt(host.externalAP),pct(host.externalRecall.avg),pct(host.fpr.avg),pct(host.stress.avg)]]),
'Việc bỏ đường dẫn làm kết quả bất biến với đường dẫn mới theo thiết kế nhưng cũng làm mất tín hiệu ở các URL phishing trên tên miền hợp lệ. Do có hai thay đổi đồng thời, chưa quy được mức chênh lệch cho riêng đường dẫn.',
'Kết quả của Hybrid đời trước khi bỏ dấu / được lưu ở [đối chứng gốc](external_no_root_slash.json). Ma trận mới thay đổi đồng thời chuẩn hóa, dữ liệu train và cách chia validation. Không thể quy mọi thay đổi hiệu suất cho riêng một yếu tố.',
'## 5. Chi phí và khả năng sử dụng',
'Máy huấn luyện '+meta.device_name+', PyTorch '+meta.torch_version+'. Thời gian train gồm chọn epoch, pretrain và xây cây khi có, loại thời gian đọc dữ liệu và chuẩn bị tensor. Khi dùng TARA, cây chạy CPU. Đo suy luận trên CPU '+cpu.cpu+', một luồng, cùng 256 URL đầu tiên của test, gồm mã hóa và chấm điểm, không gồm mở GUI hoặc nạp checkpoint. Mỗi seed đo trung vị 31 lần một URL và 9 lần một lô sau khởi động. Một số phép đo CPU diễn ra trong khi GPU đang huấn luyện các mô hình khác. Thời gian mang tính tham khảo. Bảng ghi trung bình qua seed.',
method(['Train (s)','KiB','CPU 1 URL p50 (ms)','CPU p95 (ms)','CPU 256 URL (ms)','Nhãn CPU khác trung bình /256'],d=>[d.train,d.kb,d.single,d.p95,d.batch,d.changes].map(v=>n(v.avg,3))),
'Hybrid ghi nhận FPR khóa '+pct(h.external.locked_fpr.avg)+' trên snapshot ngoài. Dùng công cụ như bộ lọc hỗ trợ kiểm tra offline. Cần dữ liệu hợp lệ với đường dẫn thực và một snapshot mới chưa quan sát để đánh giá trước khi tự động chặn.',
'### Tái lập',
'Từ thư mục gốc, chạy tuần tự các lệnh sau trong PowerShell với JDK 21, Node.js 22 và môi trường PyTorch của cuoiki.',
'~~~powershell\n.\\run.bat test\n.\\run.bat bench-test\n.\\run.bat bench-archive\n.\\run.bat bench-train --resume\n.\\run.bat bench-host\n.\\run.bat bench-cpu\n.\\run.bat bench-stats\n.\\run.bat bench-report\n~~~',
'Tham số --resume xác thực và bỏ qua các lần chạy trùng khớp. Khi muốn huấn luyện lại từ đầu, dùng bản sao sạch có dữ liệu và không có thư mục runs/bench_* trong cuoiki. Không xóa các lần chạy gốc. [Kết quả từng seed](bench_results.csv) · [Chi tiết CPU](bench_cpu.json) · [CI test](bench_test_ci.csv) · [CI ngoài](bench_external_ci.csv).']
save('NAM_THUC_NGHIEM.md',statements.join('\n\n')+'\n')
console.log(statements[2])
