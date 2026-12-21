// Model geometry is sent once. Build paths for each viewport in its original coordinates.
const colors = [
  '#dfe7ef',
  '#ff5d60',
  '#ffdf50',
  '#52ed82',
  '#46e6ef',
  '#688aff',
  '#fc78ef',
  '#e8edf2',
  '#8294a6',
  '#c5cdd6',
]
function ink({ rgb, aci }) {
  if (rgb != null) return '#' + (rgb & 0xffffff).toString(16).padStart(6, '0')
  if (aci >= 250) return 'hsl(210 8% ' + (40 + (aci - 250) * 10) + '%)'
  return (
    colors[aci] ||
    'hsl(' +
      Math.floor((aci - 10) / 10) * 15 +
      ' ' +
      (aci % 2 ? 56 : 92) +
      '% ' +
      (64 - Math.floor((aci % 10) / 2) * 6) +
      '%)'
  )
}
function inside(bounds, x1, y1, x2, y2) {
  return (
    !bounds ||
    !(
      Math.max(x1, x2) < bounds[0] ||
      Math.min(x1, x2) > bounds[2] ||
      Math.max(y1, y2) < bounds[1] ||
      Math.min(y1, y2) > bounds[3]
    )
  )
}
export function viewBounds(v) {
  const c = Math.abs(Math.cos(v.twist)),
    s = Math.abs(Math.sin(v.twist))
  const w = (v.w * c + v.h * s) / v.scale / 2,
    h = (v.w * s + v.h * c) / v.scale / 2
  return [v.cx - w, v.cy - h, v.cx + w, v.cy + h]
}

export function prepare(layout, model, refresh) {
  const images = new Map()
  const textLines = new WeakMap()
  for (const l of new Set([layout, model]))
    for (const f of l?.frames || []) {
      if (!f.preview) continue
      const img = new Image()
      img.onload = refresh
      img.src = 'data:image/png;base64,' + f.preview
      images.set(f.id, img)
    }
  // For dense drawings reuse the same paths across views with identical layer visibility.
  const cache = new Map()
  const share =
    model?.scene &&
    layout.scene.views.length * (model.lines.length + model.scene.texts.length + model.scene.arcs.length) > 5000000
  function layer(l, v) {
    const key = share && v ? JSON.stringify(v.frozen) : null
    if (key && cache.has(key)) return { ...cache.get(key), v }
    const bounds = !key && v ? viewBounds(v) : null
    const hidden = new Set(v?.frozen)
    const groups = l.scene.styles.map((style) =>
      style.aci < 0 || hidden.has(style.layer)
        ? null
        : {
            ink: ink(style),
            dash: /dash|hidden|center|虚线|轴线/i.test(style.pattern || ''),
            lines: new Path2D(),
            fill: new Path2D(),
            texts: [],
          },
    )
    for (const [x, y, u, w, i] of l.lines) {
      const path = groups[i]?.lines
      if (!path || !inside(bounds, x, y, u, w)) continue
      path.moveTo(x, y)
      path.lineTo(u, w)
    }
    for (const [i, x, y, a, b, c, d, start, end] of l.scene.arcs || []) {
      const path = groups[i]?.lines
      const w = Math.hypot(a, c),
        h = Math.hypot(b, d)
      if (!path || !inside(bounds, x - w, y - h, x + w, y + h)) continue
      const arc = new Path2D()
      arc.arc(0, 0, 1, start, end)
      path.addPath(arc, new DOMMatrix([a, b, c, d, x, y]))
    }
    for (const [i, ...xy] of l.scene.solids) {
      const path = groups[i]?.fill
      if (!path) continue
      path.moveTo(xy[0], xy[1])
      for (let j = 2; j < xy.length; j += 2) path.lineTo(xy[j], xy[j + 1])
      path.closePath()
    }
    for (const t of l.scene.texts) groups[t.style]?.texts.push(t)
    const result = { v, groups: groups.filter(Boolean), rasters: l.scene.images }
    if (key) cache.set(key, result)
    return result
  }
  const layers = []
  if (model?.scene && model !== layout) for (const v of layout.scene.views) layers.push(layer(model, v))
  layers.push(layer(layout))
  return function draw(ctx, scale, ox, oy, width, height) {
    ctx.save()
    ctx.translate(ox, oy)
    ctx.scale(scale, -scale)
    ctx.lineCap = 'round'
    ctx.lineJoin = 'round'
    for (const { v, groups, rasters } of layers) {
      if (
        v &&
        !inside(
          [0, 0, width, height],
          ox + (v.x - v.w / 2) * scale,
          oy - (v.y - v.h / 2) * scale,
          ox + (v.x + v.w / 2) * scale,
          oy - (v.y + v.h / 2) * scale,
        )
      )
        continue
      ctx.save()
      const visible = v ? viewBounds(v) : [-ox / scale, (oy - height) / scale, (width - ox) / scale, oy / scale]
      const ratio = scale * (v?.scale || 1)
      if (v) {
        ctx.beginPath()
        const p = v.clip
        if (p?.length === 3) ctx.arc(p[0], p[1], p[2], 0, Math.PI * 2)
        else if (p?.length >= 6) {
          ctx.moveTo(p[0], p[1])
          for (let i = 2; i < p.length; i += 2) ctx.lineTo(p[i], p[i + 1])
          ctx.closePath()
        } else ctx.rect(v.x - v.w / 2, v.y - v.h / 2, v.w, v.h)
        ctx.clip()
        ctx.translate(v.x, v.y)
        ctx.rotate(v.twist)
        ctx.scale(v.scale, v.scale)
        ctx.translate(-v.cx, -v.cy)
      }
      for (const {
        id,
        corners: [x, y, u, w, a, b],
      } of rasters) {
        const img = images.get(id)
        if (!img?.naturalWidth) continue
        ctx.save()
        ctx.transform(u - x, w - y, a - x, b - y, x, y)
        ctx.drawImage(img, 0, 0, 1, 1)
        ctx.restore()
      }
      ctx.lineWidth = (scale < 1 ? 0.68 : 0.95) / ratio
      for (const g of groups) {
        ctx.fillStyle = ctx.strokeStyle = g.ink
        ctx.setLineDash(g.dash ? [6 / ratio, 4 / ratio] : [])
        ctx.stroke(g.lines)
        ctx.fill(g.fill)
      }
      ctx.font = '16px "Microsoft YaHei", sans-serif'
      ctx.textBaseline = 'middle'
      for (const g of groups) {
        ctx.fillStyle = g.ink
        for (const t of g.texts) {
          const h = t.h || 10 / ratio
          if (h * ratio < 1.3) continue
          const margin = h * (t.value.length + 2) * Math.max(1, t.width || 1)
          if (!inside(visible, t.x - margin, t.y - margin, t.x + margin, t.y + margin)) continue
          ctx.save()
          ctx.translate(t.x, t.y)
          ctx.rotate(t.angle)
          ctx.scale((((t.width || 1) * h) / 16) * 0.86, -h / 16)
          ctx.textBaseline = ['alphabetic', 'bottom', 'middle', 'top'][t.vertical] || 'middle'
          ctx.textAlign = ['left', 'center', 'right'][t.align] || 'left'
          let parts = textLines.get(t)
          if (!parts) {
            parts = t.value.split(/\r?\n/)
            textLines.set(t, parts)
          }
          for (let i = 0; i < parts.length; i++)
            ctx.fillText(
              parts[i],
              0,
              (i - (t.vertical === 2 ? 0.5 : t.vertical === 1 ? 1 : 0) * (parts.length - 1)) * 21,
            )
          ctx.restore()
        }
      }
      ctx.restore()
    }
    ctx.restore()
  }
}
