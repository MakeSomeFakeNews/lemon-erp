import test from 'node:test'
import assert from 'node:assert/strict'
import { viewBounds, prepare } from '../src/components/cad/scene.js'

const view = { x: 1, y: 2, cx: 100, cy: 200, w: 40, h: 20, twist: 0, scale: 2, frozen: ['B'] }

test('viewport scale, shift and quarter turn in model coordinates', () => {
  assert.deepEqual(viewBounds(view), [90, 195, 110, 205])
  assert.deepEqual(viewBounds({ ...view, twist: Math.PI / 2 }), [95, 190, 105, 210])
})

test('crossing geometry is clipped, off-screen and frozen lines are excluded', () => {
  const segments = []
  globalThis.Path2D = class {
    moveTo(x, y) {
      segments.push([x, y])
    }
    lineTo(x, y) {
      segments.push([x, y])
    }
  }
  const scene = { styles: [], solids: [], arcs: [], texts: [], images: [], views: [view] }
  const model = {
    lines: [
      [0, 200, 210, 200, 0],
      [3, 4, 5, 6, 0],
      [100, 200, 101, 201, 1],
    ],
    scene: {
      ...scene,
      views: [],
      styles: [
        { aci: 7, layer: 'A' },
        { aci: 2, layer: 'B' },
      ],
    },
  }
  const paint = prepare({ scene, lines: [] }, model, () => {})
  assert.deepEqual(segments, [
    [0, 200],
    [210, 200],
  ])
  const calls = []
  const context = new Proxy(
    {},
    {
      get:
        (_, k) =>
        (...args) =>
          calls.push([k, ...args]),
    },
  )
  paint(context, 1, 50, 50, 500, 500)
  assert.deepEqual(
    calls.find(([k]) => k === 'rect'),
    ['rect', -19, -8, 40, 20],
  )
  assert.ok(calls.findIndex(([k]) => k === 'clip') < calls.findIndex(([k]) => k === 'stroke'))
  assert.deepEqual(calls.filter(([k]) => k === 'translate').at(-1), ['translate', -100, -200])
})

test('repainting a multiline label keeps its lines, order and anchor', () => {
  globalThis.Path2D = class {}
  const scene = {
    styles: [{ aci: 7, layer: 'A' }], solids: [], arcs: [], images: [], views: [],
    texts: [{ style: 0, x: 2, y: 4, h: 3, angle: 0, value: '板材\r\n5 mm' }]
  }
  const paint = prepare({ scene, lines: [] }, null, () => {})
  const rendered = []
  const ctx = new Proxy({}, { get: (_, key) => (...args) => {
    if (key === 'fillText') rendered.push(args)
  } })
  paint(ctx, 2, 10, 50, 200, 200)
  paint(ctx, 3, 5, 60, 200, 200)
  assert.deepEqual(rendered.map(row => row[0]), ['板材', '5 mm', '板材', '5 mm'])
  assert.deepEqual(rendered.slice(0, 2), rendered.slice(2))
})
