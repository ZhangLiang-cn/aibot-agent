#!/usr/bin/env node
// 将含有原文的结构化语料记录收缩为数字元信息，不保留标题、正文和引文。
// 本工具不复制或改变第三方数据版权，仅用于处理用户自己合法拥有的素材。
import fs from 'node:fs';
const [src,dst]=process.argv.slice(2);
if(!src||!dst) {console.error('用法：node redact.mjs 输入.json 输出.json');process.exit(2);}
const privateNames=/(?:title|name|heading|body|content|text|quote|sentence|original|raw|path|source|author|unit|location|entity|speaker|file|paragraph)/i;
const recurse=v=> {
 if(typeof v==='number'||typeof v==='boolean'||v===null)return v;
 if(typeof v==='string')return '[已清除文本]';
 if(Array.isArray(v))return v.map(recurse);
 if(v&&typeof v==='object'){
 const result={};for(const [k,val] of Object.entries(v)){
  if(privateNames.test(k))continue;
  if(val&&typeof val==='object')result[k]=recurse(val);
  else if(typeof val==='number'||typeof val==='boolean')result[k]=val;
 }
 return result;
 }
 return null;
};
try {let data=JSON.parse(fs.readFileSync(src,'utf8'));fs.writeFileSync(dst,JSON.stringify(recurse(data),null,2)+'\n','utf8');console.log('元信息脱敏已输出：'+dst);}catch(e){console.error('失败：'+e.message);process.exit(1);}
