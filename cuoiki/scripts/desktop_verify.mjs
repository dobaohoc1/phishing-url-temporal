// Kiểm tra ngoại tuyến, không ghi địa chỉ thật ra màn hình hay tệp mới.
import assert from 'node:assert/strict'
import {createHash} from 'node:crypto'
import {loadLocal} from './desktop_local.mjs'
import {project,splitData,csv} from './local_data.mjs'
const predict=loadLocal()
const rows=csv(project+'runs/bench_hybrid_s42/test_predictions.csv')
const {test}=splitData()
assert.equal(rows.length,test.length)
const ids=Array.from({length:256},(_,i)=>Math.floor(i*test.length/256))
let changed=0,maxDiff=0
const t=performance.now()
for(const i of ids){
  const {url}=test[i],ref=rows[i]
  assert.equal(createHash('sha256').update(url).digest('hex').slice(0,24),ref.id)
  const pred=predict(url)
  assert.ok(Number.isFinite(pred.phishing_score))
  maxDiff=Math.max(maxDiff,Math.abs(pred.phishing_score-Number(ref.prob)))
  changed+=Number((pred.classification==='phishing')!==Boolean(+ref.decision))
}
console.log({n:ids.length,maxDiff,changed,msPerUrl:(performance.now()-t)/ids.length})
assert.equal(changed,0)
assert.ok(maxDiff<.002)
for(const suffix of ['','?q=A','#x']){
  assert.equal(predict('https://example.org'+suffix).phishing_score,predict('https://example.org/'+suffix).phishing_score)
}
for(const invalid of ['','bad','http://', 'file:///test','https://[bad]/','https://example.org/'+'a'.repeat(8200)])assert.ok(predict(invalid).error)
console.log('Local Hybrid checks passed.')
