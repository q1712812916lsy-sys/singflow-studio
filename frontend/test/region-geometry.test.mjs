import test from 'node:test'
import assert from 'node:assert/strict'
import {containSize,boxFromPoints,moveBox} from '../src/regionGeometry.ts'

test('a wide photo uses only its displayed area, excluding letterbox margins',()=>{
  assert.deepEqual(containSize(600,400,1200,600),{width:600,height:300})
  assert.deepEqual(containSize(300,400,1200,600),{width:300,height:150})
})
test('drawing in reverse direction creates a positive normalized region',()=>{
  const r=boxFromPoints({x:.8,y:.7},{x:.2,y:.1})
  assert.equal(r.x,.2);assert.equal(r.y,.1);assert.ok(Math.abs(r.width-.6)<1e-9);assert.ok(Math.abs(r.height-.6)<1e-9)
})
test('moving a region to an edge preserves its size and stays inside the image',()=>{
  assert.deepEqual(moveBox({x:.1,y:.2,width:.3,height:.4},2,-2),{x:.7,y:0,width:.3,height:.4})
})
test('points outside the photo are clamped to the image boundary',()=>{
  assert.deepEqual(boxFromPoints({x:-.2,y:-.1},{x:1.2,y:1.5}),{x:0,y:0,width:1,height:1})
})
