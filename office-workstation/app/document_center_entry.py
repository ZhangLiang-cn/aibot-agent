"""Private standalone entry for the unchanged upstream Document Center CLI."""
from pathlib import Path
import re
import sys
sys.path.insert(0,str(Path(__file__).resolve().parent))
from ocr_runtime import attach_runtime, configure_rapidocr_offline
attach_runtime()
from docx.enum.text import WD_ALIGN_PARAGRAPH
from docx.oxml.ns import qn
from docx.oxml.text.parfmt import CT_PPr


def install_ooxml_alignment_compat():
    """Recognize LibreOffice logical alignment in the local docx reader.

    Keep the original XML and the original Skill bytes unchanged. Explicit
    paragraph direction determines the start/end mapping for legacy readback.
    """
    original = CT_PPr.jc_val

    def read(ppr):
        jc = ppr.jc
        value = jc.get(qn('w:val')) if jc is not None else None
        if value not in ('start', 'end'):
            return original.fget(ppr)
        bidi = ppr.find(qn('w:bidi'))
        rtl = bidi is not None and bidi.get(qn('w:val'), '1').lower() not in ('0', 'false', 'off')
        return WD_ALIGN_PARAGRAPH.RIGHT if ((value == 'end') != rtl) else WD_ALIGN_PARAGRAPH.LEFT

    CT_PPr.jc_val = original.getter(read)


def install_batch_column_compat():
    # The original batch command itself constructs a two-row IR: original
    # header, then one row tagged with exact Excel coordinates. This is not a
    # generic table where adjacent cells might describe key/value pairs.
    from documentflow_engine import template
    from collections import defaultdict
    original = template.extract_fields

    def batch_fields(ir):
        if len(ir.blocks)!=1 or not ir.blocks[0].table:
            return original(ir)
        table=ir.blocks[0].table
        if len(table.rows)!=2:
            return original(ir)
        headers,values=table.rows
        if len(headers)!=len(values) or not all(re.fullmatch(re.escape(table.name)+r'!R[0-9]+C[0-9]+',x.source or '') for x in values):
            return original(ir)
        result=defaultdict(list)
        for header,cell in zip(headers,values):
            label=header.text.strip(); value=cell.text.strip()
            canonical=template.canonical(label)
            if canonical and value and len(label)<=50 and len(value)<=1000:
                result[canonical].append({'field':label,'value':value,'source':cell.source})
        return {key:entries for key,entries in result.items() if len(entries)==1}

    template.extract_fields=batch_fields


if __name__ == '__main__':
    install_ooxml_alignment_compat()
    configure_rapidocr_offline()
    if len(sys.argv)>1 and sys.argv[1]=='batch':
        install_batch_column_compat()
    from documentflow_engine.cli import main
    raise SystemExit(main())
