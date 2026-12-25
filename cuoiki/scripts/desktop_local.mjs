// Chấm Hybrid trực tiếp từ model.pt bằng bộ suy luận đã dùng cho XAI.
// Chỉ đọc các trường số và từ vựng của định dạng đã kiểm tra, không thực thi pickle.
import {readFileSync} from 'node:fs'
import {createInterface} from 'node:readline'
import {isIP} from 'node:net'
import {resolve} from 'node:path'
import {fileURLToPath} from 'node:url'
import {zipEntries} from './read_zip.mjs'
import {loadHybrid} from './hybrid_checkpoint.mjs'
import {parts,project,sha256} from './local_data.mjs'

const dir = project+'runs/bench_hybrid_s42/'
const check = ok => { if(!ok) throw Error('Sai định dạng hoặc mã băm của Hybrid. Kiểm tra model.pt và metrics.json.') }
function preprocessing(file,meta){
  check(meta.model==='hybrid' && meta.seed===42 && meta.config.max_len===200 && sha256(file)===meta.checkpoint_sha256)
  const buffer=zipEntries(file).get('model/data.pkl')()
  let p=0
  const take=char=>{check(buffer[p]===char.charCodeAt(0));p++}
  function memo(){
    if(buffer[p]===113)p+=2
    else{take('r');p+=4}
  }
  function field(key){
    const name=Buffer.from(key)
    const size=Buffer.alloc(4);size.writeUInt32LE(name.length)
    const pat=Buffer.concat([Buffer.from('X'),size,name])
    const i=buffer.indexOf(pat,p);check(i>=0);p=i+pat.length;memo()
  }
  function number(){take('G');const x=buffer.readDoubleBE(p);p+=8;check(Number.isFinite(x));return x}
  function vector(key,n){field(key);take(']');memo();take('(');const a=Array.from({length:n},number);take('e');return a}
  field('preprocessing');field('vocab');take('}');memo();take('(')
  const vocab=new Map()
  for(let i=0;i<68;i++){
    take('X');const n=buffer.readUInt32LE(p);p+=4;check(n<=8)
    const key=buffer.toString('utf8',p,p+n);p+=n;memo();take('K')
    check(buffer[p++]===i);vocab.set(key,i)
  }
  take('u');check(vocab.size===68 && vocab.get('<pad>')===0 && vocab.get('<unk>')===1)
  const mean=vector('mean',20),scale=vector('scale',20)
  check(scale.every(v=>v>0))
  field('threshold');const threshold=number()
  const [a,b]=vector('platt',2)
  field('root_path');check(buffer[p]===136)
  check(threshold===meta.threshold && a===meta.platt[0] && b===meta.platt[1])
  return {mean,scale,vocab,a,b,threshold}
}

const brands=['paypal','apple','google','facebook','amazon','microsoft','bank','secure','login','verify']
function parse(url){
  const clean=url.replace(/[\t\r\n]/g,'')
  const found=clean.match(/^https?:\/\/([^/?#]+)([^?#]*)/i)
  if(!found)return null
  const authority=found[1].split('@').at(-1)
  if(/[[\]]/.test(authority)){
    const addr=authority.match(/^\[([^\]]+)\](?::.*)?$/)
    if(!addr || isIP(addr[1])!==6)return null
  }
  const {host,path}=parts(clean)
  if(!host)return null
  const end=url.search(/[?#]/),cut=end===-1?url.length:end
  return {host,path,value:found[2]?url:url.slice(0,cut)+'/'+url.slice(cut)}
}

function features({host,path,value}){
  const lower=value.toLowerCase(),chars=[...lower],n=chars.length
  const digits=chars.filter(ch=>/[\p{Nd}⁰¹²³⁴⁵⁶⁷⁸⁹₀-₉]/u.test(ch)).length
  const tally=new Uint32Array(256)
  for(const ch of chars)if(ch.codePointAt(0)<256)tally[ch.codePointAt(0)]++
  let entropy=0
  for(const v of tally)if(v)entropy-=v/n*Math.log2(v/n)
  const ip=host.split('.')
  return [n,[...host].length,[...path].length,...[...'.-_/?=%@'].map(ch=>lower.split(ch).length-1),
    digits,digits/n,entropy,host.split('.').length-1,
    Number(ip.length===4 && ip.every(v=>/^\d+$/.test(v)&&Number(v)<=255)),Number(host.includes(':')),
    Number(lower.includes('@')),Number(lower.startsWith('https')),brands.filter(k=>lower.includes(k)).length]
}

export function loadLocal(){
  const file=dir+'model.pt'
  const {meta}=JSON.parse(readFileSync(dir+'metrics.json','utf8'))
  const {vocab,mean,scale,a,b,threshold}=preprocessing(file,meta)
  const model=loadHybrid(file)
  return (raw,index=0)=>{
    const url=typeof raw==='string'?raw.trim():'',row={input:index+1,url}
    if([...url].length>8192)return {...row,error:'URL dài quá 8.192 ký tự.'}
    const parsed=parse(url)
    if(!parsed)return {...row,error:'Cần URL HTTP hoặc HTTPS có hostname.'}
    const ids=[...parsed.value.toLowerCase()].slice(0,200).map(ch=>vocab.get(ch)??1)
    const f=Math.fround
    const lexical=features(parsed).map((x,i)=>f(f(f(x)-mean[i])/scale[i]))
    const {logit}=model.predict(model.encode(ids),ids.length,lexical)
    const score=1/(1+Math.exp(-(a*logit+b)))
    check(Number.isFinite(score))
    return {...row,phishing_score:score,threshold,classification:score>=threshold?'phishing':'benign'}
  }
}
const send=payload=>process.stdout.write(JSON.stringify(payload)+'\n')
async function serve(){
  send({type:'progress',stage:'model'})
  const score=loadLocal()
  score('https://example.org/')
  send({type:'ready',model:'bench_hybrid_s42 (CPU, Node.js)'})
  const lines=createInterface({input:process.stdin,crlfDelay:Infinity})
  for await(const line of lines){
    try{
      const {urls}=JSON.parse(line)
      if(!Array.isArray(urls)||!urls.length||urls.length>2000)throw Error('Mỗi lượt cần từ 1 đến 2.000 URL.')
      const rows=[]
      for(let i=0;i<urls.length;i++){
        rows.push(score(urls[i],i))
        if((i+1)%25===0 && i+1<urls.length)send({type:'scoring',done:i+1,total:urls.length})
      }
      send({type:'result',rows})
    }catch(err){send({type:'error',message:err.message})}
  }
}
if(resolve(process.argv[1]??'')===fileURLToPath(import.meta.url)){
  serve().catch(err=>{send({type:'error',message:err.message});process.exitCode=1})
}
