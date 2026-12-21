// Millimetres, kg/m³ and pieces. Never infer density from a dimension string.
const positive = (n) => Number.isFinite(n) && n > 0
export const roundQty = (n) => (positive(n) ? Math.round((n + Number.EPSILON * n) * 10000) / 10000 : null)
const round = roundQty

export function infer(row, unit) {
  const original = row.spec || ''
  const tail = row.raw?.split(original)[1] || ''
  const suffix = original.match(/(毫米|厘米|米|mm|cm|m)$/i) || tail.match(/^\s*(毫米|厘米|米|mm|cm|m)(?![a-z])/i)
  const factor = { mm: 1, cm: 10, m: 1000, 毫米: 1, 厘米: 10, 米: 1000 }[suffix?.[1].toLowerCase() || unit]
  if (!factor) return {}
  const size = original
    .replace(/(毫米|厘米|米|mm|cm|m)$/i, '')
    .replace(/\s/g, '')
    .replace(/[xX×]/g, '*')
  const plate = size.match(/^([\d.]+)板([\d.]+)\*([\d.]+)$/)
  if (plate) {
    row.length ??= +plate[3] * factor
    return { shape: 'plate', width: +plate[2] * factor, thickness: +plate[1] * factor }
  }
  const dims = size
    .replace(/方通|方管|矩形管|圆管|圆棒|钢棒|钢筋/g, '')
    .replace(/^Φ/, '')
    .split('*')
    .map((x) => +x * factor)
  if (!dims.every(positive)) return {}
  const [width, height, thickness] = dims
  const text = (row.name || '') + size
  if (/圆棒|钢棒|钢筋/.test(text) && dims.length === 1) return { shape: 'bar', width }
  if (/圆管/.test(text) && dims.length >= 2) {
    if (dims.length === 3) row.length ??= thickness
    return { shape: 'round', width, thickness: height }
  }
  if (/方通|方管|矩形管/.test(text) && height) return { shape: 'tube', width, height, thickness }
  if (/钢板|铁板|铝板/.test(text) && dims.length === 3) {
    row.length ??= height
    return { shape: 'plate', width, thickness }
  }
  // A four-number callout suggests dimensions, not a confirmed cross-section.
  return dims.length === 4 ? { width, height, thickness } : {}
}

export function measure(row) {
  const { width: w, height: h, thickness: t, density, shape } = row.measure || {}
  const length = positive(row.length) && positive(row.count) ? row.length * row.count : null
  let section, area
  if (length && positive(w)) {
    if (shape === 'plate') {
      area = (length * w) / 1e6
      if (positive(t)) section = w * t
    } else if (shape === 'tube' && positive(h) && positive(t) && 2 * t < Math.min(w, h))
      section = w * h - (w - 2 * t) * (h - 2 * t)
    else if (shape === 'round' && positive(t) && 2 * t < w) section = Math.PI * t * (w - t)
    else if (shape === 'bar') section = (Math.PI * w * w) / 4
  }
  const kg = section && positive(density) ? (section * length * density) / 1e9 : null
  return { metres: round(length / 1000), area: round(area), kg: round(kg), tonnes: round(kg / 1000) }
}

export function usage(row) {
  const unit = row.unit?.toLowerCase()
  const m = measure(row)
  if (['件', '条', '根', '支', '个', '块', '张', 'pcs'].includes(unit)) return round(row.count)
  if (['米', 'm'].includes(unit)) return m.metres
  if (['毫米', 'mm'].includes(unit)) return m.metres && round(row.count * row.length)
  if (['平方米', '㎡', 'm²', 'm2', '平米'].includes(unit)) return m.area
  if (['公斤', '千克', 'kg'].includes(unit)) return m.kg
  if (['吨', 't'].includes(unit)) return m.tonnes
  return null
}

export function groups(rows) {
  const map = new Map()
  for (const row of rows) {
    if (!row.raw) continue
    const key = row.raw.replace(/\s/g, '')
    if (!map.has(key)) map.set(key, [])
    map.get(key).push(row)
  }
  return [...map.values()].filter((items) => items.length > 1)
}
