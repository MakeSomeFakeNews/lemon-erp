import QRCode from 'qrcode'
import { formatQty } from '@/components/wms/wms'
import { t } from '@/locales'
import { defaultCompanyName, printHtml } from '@/utils/print'

const esc = (v) => String(v ?? '').replace(/[&<>"]/g, (c) => ({ '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;' })[c])

/**
 * 工序流转卡（A5 横向）：随产品在工序间流转，二维码内容为工单号，在小程序「报工」「我的任务」中扫码进入该工单；
 * 每道工序留出合格、报废、操作员、日期手写栏
 */
export async function flowCardHtml(wo) {
  const qr = await QRCode.toString(wo.woNo, { type: 'svg', margin: 0, errorCorrectionLevel: 'M' })
  const k = (key) => esc(t('mes.flowCard.' + key))
  const field = (label, value) => `<div class="field"><span>${label}</span><b>${esc(value || '-')}</b></div>`
  const rows = (wo.ops || [])
    .map((o) => `<tr><td class="c">${esc(o.seq)}</td><td>${esc(o.name)}${o.firstArticle === 1 ? ` <em>${k('firstArticle')}</em>` : ''}${o.outsource === 1 ? ` <em>${k('outsource')}</em>` : ''}</td>
      <td>${esc(o.workCenterName)}</td><td></td><td></td><td></td><td></td></tr>`)
    .join('')
  return `<!doctype html><html><head><meta charset="utf-8"><title>${k('title')} ${esc(wo.woNo)}</title><style>
    @page { size: A5 landscape; margin: 8mm; }
    * { box-sizing: border-box; }
    body { margin: 0; font-family: -apple-system, "PingFang SC", "Microsoft YaHei", sans-serif; font-size: 10pt; color: #000; }
    .head { display: flex; justify-content: space-between; gap: 6mm; margin-bottom: 4mm; }
    .company { font-size: 9pt; color: #444; }
    h1 { margin: 1mm 0 3mm; font-size: 16pt; }
    .fields { display: grid; grid-template-columns: 1fr 1fr; gap: 1.5mm 6mm; }
    .field span { color: #444; margin-right: 2mm; }
    .main { flex: 1; min-width: 0; }
    .qr { flex: 0 0 28mm; text-align: center; font-size: 8pt; }
    .qr svg { width: 28mm; height: 28mm; display: block; margin-bottom: 1mm; }
    table { width: 100%; border-collapse: collapse; }
    thead { display: table-header-group; }
    tr { page-break-inside: avoid; }
    th, td { border: 1px solid #000; padding: 1.5mm 2mm; text-align: left; }
    td { height: 9mm; }
    .c { text-align: center; }
    em { font-style: normal; font-size: 8pt; border: 1px solid #000; padding: 0 1mm; }
    .remark { margin-top: 3mm; }
  </style></head><body>
    <div class="head"><div class="main"><div class="company">${esc(defaultCompanyName())}</div><h1>${k('title')}</h1><div class="fields">
      ${field(k('woNo'), wo.woNo)}${field(k('qty'), `${formatQty(wo.qty)} ${wo.unit || ''}`)}
      ${field(k('product'), `${wo.materialCode} ${wo.materialName}`)}${field(k('spec'), wo.spec)}
      ${field(k('plan'), `${wo.planStart || '-'} ~ ${wo.planEnd || '-'}`)}${field(k('bom'), wo.bomVersion)}
    </div></div><div class="qr">${qr}${k('scan')}</div></div>
    <table><thead><tr><th class="c" style="width:10mm">${k('seq')}</th><th>${k('op')}</th><th style="width:30mm">${k('workCenter')}</th><th style="width:20mm">${k('good')}</th>
      <th style="width:18mm">${k('scrap')}</th><th style="width:24mm">${k('operator')}</th><th style="width:24mm">${k('date')}</th></tr></thead><tbody>${rows}</tbody></table>
    ${wo.remark ? `<div class="remark">${k('remark')}：${esc(wo.remark)}</div>` : ''}
  </body></html>`
}

export async function printFlowCard(wo) {
  printHtml(await flowCardHtml(wo))
}
