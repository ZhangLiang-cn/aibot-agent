'use strict'
const fs=require('node:fs')
const http=require('node:http')
const path=require('node:path')
const {randomBytes,timingSafeEqual}=require('node:crypto')

const ID=/^[A-Za-z0-9_-]{1,80}$/
const TARGET=/^[a-f0-9]{64}$/
const KEY=/^[!-~]{1,1200}$/
const LINUX=new Set(['gnome_libsecret','kwallet','kwallet5','kwallet6'])
const MAX_BODY=4096

function createVault(directory,secure,platform=process.platform){
  // Electron's basic_text backend uses a public hard-coded key. Do not use it.
  function available(){
    try{
      return !!secure.isEncryptionAvailable()&&
        (platform==='linux'?LINUX.has(secure.getSelectedStorageBackend()):['darwin','win32'].includes(platform))
    }catch{return false}
  }
  function location(id){if(!ID.test(id))throw Error('Invalid model ID');return path.join(directory,id+'.bin')}
  function erase(id){
    try{fs.rmSync(location(id),{force:true});return true}catch{return false}
  }
  function read(id,target){
    if(!available()||!TARGET.test(target))return ''
    try{
      const p=location(id),st=fs.lstatSync(p)
      if(!st.isFile()||st.size>16384)return ''
      const payload=JSON.parse(secure.decryptString(fs.readFileSync(p)))
      return payload?.id===id&&payload.target===target&&typeof payload.key==='string'&&KEY.test(payload.key)?payload.key:''
    }catch{return ''}
  }
  function write(id,target,key){
    if(!available()||!TARGET.test(target)||!KEY.test(key))return false
    let temp
    try{
      const file=location(id)
      fs.mkdirSync(directory,{recursive:true,mode:0o700})
      if(!fs.lstatSync(directory).isDirectory())return false
      const data=secure.encryptString(JSON.stringify({id,target,key}))
      temp=file+'.'+randomBytes(8).toString('hex')+'.tmp'
      fs.writeFileSync(temp,data,{mode:0o600,flag:'wx'})
      fs.renameSync(temp,file)
      return true
    }catch{return false}finally{if(temp)try{fs.rmSync(temp,{force:true})}catch{}}
  }
  return {available,read,write,erase}
}

// Private child-process channel. The token is distinct from the workbench API
// token. Renderer code and the ordinary model API never receive this token.
async function openVaultBroker(vault){
  const secret=randomBytes(32).toString('base64url')
  const auth=Buffer.from('Bearer '+secret)
  const server=http.createServer((req,res)=>{
    function reply(n,body){
      res.writeHead(n,{'Content-Type':'application/json','Cache-Control':'no-store','Connection':'close'})
      res.end(JSON.stringify(body))
    }
    const supplied=Buffer.from(req.headers.authorization||'')
    if(req.method!=='POST'||req.url!=='/private/model-key'||req.headers.origin||
      supplied.length!==auth.length||!timingSafeEqual(supplied,auth)){
      reply(403,{ok:false});return
    }
    if(!/^\d+$/.test(req.headers['content-length']||'')||Number(req.headers['content-length'])>MAX_BODY){reply(413,{ok:false});return}
    let size=0;const data=[]
    req.on('data',chunk=>{size+=chunk.length;if(size>MAX_BODY)req.destroy();else data.push(chunk)})
    req.on('end',()=>{
      let row
      try{row=JSON.parse(Buffer.concat(data).toString('utf8'))}catch{reply(400,{ok:false});return}
      if(row?.op==='status'){reply(200,{status:vault.available()?'protected':'session'});return}
      if(typeof row?.id!=='string'||!ID.test(row.id)){reply(400,{ok:false});return}
      if(row.op==='clear'){reply(200,{ok:vault.erase(row.id)});return}
      if(typeof row.target!=='string'||!TARGET.test(row.target)){reply(400,{ok:false});return}
      if(row.op==='read'){reply(200,{key:vault.read(row.id,row.target)});return}
      if(row.op==='save'&&typeof row.key==='string'&&KEY.test(row.key)){reply(200,{ok:vault.write(row.id,row.target,row.key)});return}
      reply(400,{ok:false})
    })
    req.on('error',()=>{})
  })
  server.requestTimeout=4000
  server.headersTimeout=4000
  await new Promise((resolve,reject)=>{server.once('error',reject);server.listen(0,'127.0.0.1',resolve)})
  server.unref()
  return {port:server.address().port,secret,close(){server.close()}}
}

module.exports={createVault,openVaultBroker}
