import test from 'node:test'
import assert from 'node:assert/strict'
import { infer, measure, usage, groups, roundQty } from '../src/components/cad/measure.js'

test('4 × 3700 mm rectangular tube, verified size and density', () => {
  const r = { spec: '80*80*2.0*3700', count: 4, length: 3700, unit: 'kg' }
  r.measure = infer(r, 'mm')
  assert.equal(usage(r), null)
  r.measure.shape = 'tube'
  assert.equal(usage(r), null)
  r.measure.density = 7850
  assert.equal(usage(r), 72.4963)
  assert.equal(usage({ ...r, unit: '米' }), 14.8)
  assert.equal(usage({ ...r, unit: '吨' }), 0.0725)
  r.measure.thickness = 40
  assert.equal(usage(r), null)
})
test('plate area in m² and weight in kg', () => {
  const r = { spec: '5.0板 16*25', count: 2, unit: '㎡' }
  r.measure = infer(r, 'mm')
  assert.equal(usage(r), 0.0008)
  assert.equal(measure(r).kg, null)
  r.measure.density = 7850
  assert.equal(measure(r).kg, 0.0314)
  assert.deepEqual(infer({ spec: r.spec }, ''), {})
})
test('pipe and round bar', () => {
  const r = { length: 1000, count: 1, measure: { width: 20, shape: 'round', thickness: 2, density: 7850 } }
  assert.equal(measure(r).kg, +(Math.PI * 36 * 0.00785).toFixed(4))
  r.measure.shape = 'bar'
  assert.equal(measure(r).kg, +(Math.PI * 100 * 0.00785).toFixed(4))
  r.count = null
  assert.equal(measure(r).kg, null)
})
test('duplicate groups preserve all instances', () => {
  const rows = [{ raw: '立柱 2件' }, { raw: '立柱\n2件' }, { raw: '立柱 3件' }]
  assert.deepEqual(groups(rows), [rows.slice(0, 2)])
})

test('local section units override the drawing and recognition is scale independent', () => {
  const plate = { name: '铝板', spec: '250*120*1.5', raw: '铝板 250*120*1.5mm', count: 3 }
  plate.measure = infer(plate, 'cm')
  assert.equal(measure(plate).area, 0.09)
  const pipe = { name: '圆管', spec: 'Φ4*0.2*90', count: 4 }
  pipe.measure = infer(pipe, 'cm')
  assert.equal(measure(pipe).metres, 3.6)
  assert.equal(infer({ name: '圆棒', spec: 'Φ24mm' }, '').width, 24)
})

test('四位小数边界及小用量提示值', () => {
  const row = { length: 100, count: 1, unit: 't', measure: { shape: 'plate', width: 100, thickness: 5, density: 7850 } }
  assert.equal(usage(row), 0.0004)
  assert.equal(usage({ ...row, length: 1 }), 0)
})

test('positive quantities use four-decimal half-up rounding', () => {
  assert.equal(roundQty(1.23445), 1.2345)
  assert.equal(roundQty(0.00005), 0.0001)
  assert.equal(roundQty(0.00004), 0)
})
