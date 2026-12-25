// Chuẩn bị file ghép cặp từ các lần chạy gốc. Không xuất chuỗi URL.
import {mkdirSync,readFileSync,writeFileSync} from 'node:fs'
import {csv,parts,project,processed,sha256,splitData} from './local_data.mjs'
import {createHash} from 'node:crypto'
const hash = x=>createHash('sha256').update(x).digest('hex').slice(0,24)
const {test,train,valid}=splitData()
if(test.length!==14145 || train.length!==71082 || valid.length!==13968) throw Error('split mismatch')
const digest=sha256(processed)
for (const model of ['hybrid','cnn_bilstm','bilstm','patch_transformer','charcnn','transformer','lexical','kernel5','no_attention','no_lexical','focal']) {
 for(const seed of [42,7,123]){
 const ablation=['kernel5','no_attention','no_lexical','focal'].includes(model)
 const old=project+'runs/'+(ablation?'ablation':'main')+'_'+model+'_s'+seed+'/'
 const {meta,test:summary}=JSON.parse(readFileSync(old+'metrics.json'))
 const rows=csv(old+'test_predictions.csv')
 if(meta.data_sha256!==digest||meta.seed!==seed||rows.length!==test.length)throw Error('inconsistent run')
 const data=rows.map((r,i)=>{
  if(r.url!==test[i].url||+r.label!==test[i].label||r.verification_time!==test[i].time)throw Error('order mismatch '+i)
  return [hash(r.url),hash(test[i].domain),r.label,r.prob,Number(+r.prob>=summary.threshold)].join(',')
 })
 const dest=project+'.build/archive_'+model+'_s'+seed+'/'
 mkdirSync(dest,{recursive:true})
 writeFileSync(dest+'test_predictions.csv','id,domain,label,prob,decision\n'+data.join('\n')+'\n')
 }
}
console.log('33 saved predictions checked against strict test')
