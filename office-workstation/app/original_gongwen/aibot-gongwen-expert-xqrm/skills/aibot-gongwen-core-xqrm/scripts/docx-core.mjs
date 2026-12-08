/* AIBOT Gongwen DOCX creator - dependency-free Open XML package implementation.
   Stores Unicode text as XML, all paragraphs including body in black bold FangSong. */
function xmlEsc(v) { return String(v).replace(/&/g,'&amp;').replace(/</g,'&lt;').replace(/>/g,'&gt;').replace(/"/g,'&quot;').replace(/'/g,'&apos;'); }
function plain(v) { return String(v).replace(/\*\*/g,'').replace(/__(.*?)__/g,'$1').replace(/`/g,'').trim(); }
function blocksFromMarkdown(source) {
  const lines=String(source).replace(/\r\n?/g,'\n').replace(/^\uFEFF/,'').split('\n');
  let blocks=[]; let hasTitle=false;let insideTable=false;
  for(let i=0;i<lines.length;i++) {
    let raw=lines[i].trim();
    if(!raw) {insideTable=false;continue;}
    if(/^\|.*\|$/.test(raw)) {
      const vals=raw.slice(1,-1).split('|').map(x=>plain(x));
      if(vals.every(x=>/^:?-{3,}:?$/.test(x.replace(/\s/g,'')))) continue;
      blocks.push({kind:'tableRow',cells:vals,header:!insideTable});insideTable=true;continue;
    }
    insideTable=false;
    const markdown=/^(#{1,4})\s+(.+)$/.exec(raw);
    let value=plain(markdown?markdown[2]:raw);
    if(!value) continue;
    let kind;
    if(!hasTitle) {kind='title';hasTitle=true;}
    else if(markdown) {kind=['title','heading1','heading2','heading3'][Math.min(markdown[1].length-1,3)]||'heading3'; if(kind==='title')kind='heading1';}
    else if(/^[一二三四五六七八九十百]+[、．.]/.test(value)) kind='heading1';
    else if(/^[（(][一二三四五六七八九十百]+[)）]/.test(value)) kind='heading2';
    else if(/^\d+[.、．]\s*[^\d\s]/.test(value)) kind='heading3';
    else if(/^【[^】]{1,28}】$/.test(value)) kind='heading2';
    else kind='body';
    blocks.push({kind,value});
  }
  return blocks;
}
function rPr(sz) {return `<w:rPr><w:rFonts w:ascii="FangSong" w:hAnsi="FangSong" w:eastAsia="仿宋" w:cs="FangSong"/><w:b/><w:bCs/><w:color w:val="000000"/><w:sz w:val="${sz}"/><w:szCs w:val="${sz}"/></w:rPr>`;}
function run(v,size=32) {return `<w:r>${rPr(size)}<w:t xml:space="preserve">${xmlEsc(v)}</w:t></w:r>`;}
function makeParagraph(b) {
  const k=b.kind;
  const body=k==='body';
  const sz=k==='title'?44:32;
  const align=k==='title'?'center':'left';
  const before=k==='heading1'?200:k==='heading2'?120:k==='title'?260:0;
  const after=k==='title'?300:k==='heading1'?120:k==='heading2'?90:70;
  const first=body?640:0;
  const props=`<w:pPr><w:jc w:val="${align}"/><w:spacing w:before="${before}" w:after="${after}" w:line="360" w:lineRule="auto"/>`+(first?`<w:ind w:firstLine="${first}"/>`:'')+`<w:keepLines/>${!body?'<w:keepNext/>':''}</w:pPr>`;
  return `<w:p>${props}${run(b.value,sz)}</w:p>`;
}
function makeCell(v) {
  const p=`<w:p><w:pPr><w:spacing w:before="60" w:after="60" w:line="360" w:lineRule="auto"/></w:pPr>${run(v,28)}</w:p>`;
  return `<w:tc><w:tcPr><w:tcW w:w="0" w:type="auto"/><w:tcMar><w:top w:w="90" w:type="dxa"/><w:left w:w="100" w:type="dxa"/><w:bottom w:w="90" w:type="dxa"/><w:right w:w="100" w:type="dxa"/></w:tcMar></w:tcPr>${p}</w:tc>`;
}
function makeTable(rows) {
  let count=Math.max(1,...rows.map(r=>r.cells.length));
  let widths=Array(count).fill(Math.floor(9000/count));
  return `<w:tbl><w:tblPr><w:tblW w:w="9000" w:type="dxa"/><w:tblBorders><w:top w:val="single" w:sz="6"/><w:left w:val="single" w:sz="6"/><w:bottom w:val="single" w:sz="6"/><w:right w:val="single" w:sz="6"/><w:insideH w:val="single" w:sz="6"/><w:insideV w:val="single" w:sz="6"/></w:tblBorders></w:tblPr><w:tblGrid>${widths.map(w=>`<w:gridCol w:w="${w}"/>`).join('')}</w:tblGrid>${rows.map(r=>`<w:tr>${Array.from({length:count},(_,i)=>makeCell(r.cells[i]||'')).join('')}</w:tr>`).join('')}</w:tbl>`;
}
function makeDocument(blocks) {
  let body='';
  for(let i=0;i<blocks.length;){
    if(blocks[i].kind==='tableRow') {
      let rows=[];while(i<blocks.length && blocks[i].kind==='tableRow')rows.push(blocks[i++]);
      body+=makeTable(rows);
    } else body+=makeParagraph(blocks[i++]);
  }
  body+=`<w:sectPr><w:pgSz w:w="11906" w:h="16838"/><w:pgMar w:top="1417" w:right="1417" w:bottom="1417" w:left="1417" w:header="708" w:footer="708" w:gutter="0"/></w:sectPr>`;
  return `<?xml version="1.0" encoding="UTF-8" standalone="yes"?><w:document xmlns:w="http://schemas.openxmlformats.org/wordprocessingml/2006/main"><w:body>${body}</w:body></w:document>`;
}
function makeStyles() {
 let normal=`<w:style w:type="paragraph" w:default="1" w:styleId="Normal"><w:name w:val="Normal"/><w:pPr><w:spacing w:line="360" w:lineRule="auto"/></w:pPr>${rPr(32)}</w:style>`;
 return `<?xml version="1.0" encoding="UTF-8" standalone="yes"?><w:styles xmlns:w="http://schemas.openxmlformats.org/wordprocessingml/2006/main"><w:docDefaults><w:rPrDefault>${rPr(32)}</w:rPrDefault><w:pPrDefault><w:pPr><w:spacing w:line="360" w:lineRule="auto"/></w:pPr></w:pPrDefault></w:docDefaults>${normal}</w:styles>`;
}
function contentFiles(md){
 const bl=blocksFromMarkdown(md);
 if(!bl.length) throw Error('稿件为空，请提供正文内容');
 return {
  '[Content_Types].xml':`<?xml version="1.0" encoding="UTF-8" standalone="yes"?><Types xmlns="http://schemas.openxmlformats.org/package/2006/content-types"><Default Extension="rels" ContentType="application/vnd.openxmlformats-package.relationships+xml"/><Default Extension="xml" ContentType="application/xml"/><Override PartName="/word/document.xml" ContentType="application/vnd.openxmlformats-officedocument.wordprocessingml.document.main+xml"/><Override PartName="/word/styles.xml" ContentType="application/vnd.openxmlformats-officedocument.wordprocessingml.styles+xml"/><Override PartName="/docProps/core.xml" ContentType="application/vnd.openxmlformats-package.core-properties+xml"/><Override PartName="/docProps/app.xml" ContentType="application/vnd.openxmlformats-officedocument.extended-properties+xml"/></Types>`,
  '_rels/.rels':`<?xml version="1.0" encoding="UTF-8" standalone="yes"?><Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships"><Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument" Target="word/document.xml"/><Relationship Id="rId2" Type="http://schemas.openxmlformats.org/package/2006/relationships/metadata/core-properties" Target="docProps/core.xml"/><Relationship Id="rId3" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/extended-properties" Target="docProps/app.xml"/></Relationships>`,
  'word/_rels/document.xml.rels':`<?xml version="1.0" encoding="UTF-8" standalone="yes"?><Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships"><Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/styles" Target="styles.xml"/></Relationships>`,
  'word/styles.xml':makeStyles(),
  'word/document.xml':makeDocument(bl),
  'docProps/core.xml':`<?xml version="1.0" encoding="UTF-8" standalone="yes"?><cp:coreProperties xmlns:cp="http://schemas.openxmlformats.org/package/2006/metadata/core-properties" xmlns:dc="http://purl.org/dc/elements/1.1/" xmlns:dcterms="http://purl.org/dc/terms/" xmlns:dcmitype="http://purl.org/dc/dcmitype/" xmlns:xsi="http://www.w3.org/2001/XMLSchema-instance"><dc:creator>AIBOT</dc:creator><cp:lastModifiedBy>AIBOT</cp:lastModifiedBy><dc:title>公文助手专业版文档</dc:title></cp:coreProperties>`,
  'docProps/app.xml':`<?xml version="1.0" encoding="UTF-8" standalone="yes"?><Properties xmlns="http://schemas.openxmlformats.org/officeDocument/2006/extended-properties"><Application>AIBOT Document Exporter</Application></Properties>`
 };
}
const utf8=new TextEncoder();
let crcTable=null;
function crc32(arr){
 if(!crcTable){crcTable=Array.from({length:256},(_,i)=>{let v=i;for(let j=0;j<8;j++)v=v&1?0xEDB88320^(v>>>1):v>>>1;return v>>>0;});}
 let c=0xffffffff;for(const b of arr)c=crcTable[(c^b)&255]^(c>>>8);return(c^0xffffffff)>>>0;
}
function u16(n){return [n&255,(n>>>8)&255];}
function u32(n){return[n&255,(n>>>8)&255,(n>>>16)&255,(n>>>24)&255];}
function concatChunks(chunks){let len=chunks.reduce((n,c)=>n+c.length,0);let result=new Uint8Array(len),pos=0;for(let c of chunks){result.set(c,pos);pos+=c.length;}return result;}
function makeZip(files){
 let local=[], central=[], offset=0, count=0;
 for(const [filename,content] of Object.entries(files)){
  const name=utf8.encode(filename), data=utf8.encode(content), crc=crc32(data), length=data.length;
  // Standard ZIP STORE; UTF-8 flag bit 11 enables Unicode entry names.
  const localHeader=Uint8Array.from([...u32(0x04034b50),...u16(20),...u16(0x0800),...u16(0),...u16(0),...u16(0),...u32(crc),...u32(length),...u32(length),...u16(name.length),...u16(0)]);
  const centralHeader=Uint8Array.from([...u32(0x02014b50),...u16(20),...u16(20),...u16(0x0800),...u16(0),...u16(0),...u16(0),...u32(crc),...u32(length),...u32(length),...u16(name.length),...u16(0),...u16(0),...u16(0),...u16(0),...u32(0),...u32(offset)]);
  local.push(localHeader,name,data); central.push(centralHeader,name);
  offset+=localHeader.length+name.length+data.length; count++;
 }
 const center=concatChunks(central),tail=Uint8Array.from([...u32(0x06054b50),...u16(0),...u16(0),...u16(count),...u16(count),...u32(center.length),...u32(offset),...u16(0)]);
 return concatChunks([...local,center,tail]);
}
function createDocx(md){return makeZip(contentFiles(md));}
export {createDocx,blocksFromMarkdown};
