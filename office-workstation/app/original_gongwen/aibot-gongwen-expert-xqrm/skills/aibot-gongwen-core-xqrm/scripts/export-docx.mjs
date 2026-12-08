#!/usr/bin/env node
import {readFile,writeFile} from 'node:fs/promises';
import {createDocx} from './docx-core.mjs';
const [,,source,target]=process.argv;
if(!source||!target||['--help','-h'].includes(source)){
 console.log('用法: node export-docx.mjs 输入稿件.md 输出文档.docx');
 console.log('Word 默认全篇仿宋、黑色加粗，支持基础 Markdown 与编号标题。');
 process.exit(!source||['--help','-h'].includes(source)?0:1);
}
if(!target.toLowerCase().endsWith('.docx')){console.error('输出路径必须以 .docx 结尾');process.exit(2);}
try{
 const text=await readFile(source,'utf8');
 const bytes=createDocx(text);
 await writeFile(target,bytes);
 console.log(`已生成 Word 文档：${target}（${bytes.byteLength} 字节）`);
}catch(e){console.error(`导出失败：${e.message}`);process.exit(1);}
