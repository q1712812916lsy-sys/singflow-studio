export const clamp=(value:number,min=0,max=1)=>Math.max(min,Math.min(max,value))
export function containSize(containerWidth:number,containerHeight:number,imageWidth:number,imageHeight:number){
  if(Math.min(containerWidth,containerHeight,imageWidth,imageHeight)<=0)return {width:0,height:0}
  const scale=Math.min(containerWidth/imageWidth,containerHeight/imageHeight)
  return {width:imageWidth*scale,height:imageHeight*scale}
}
export function boxFromPoints(a:{x:number;y:number},b:{x:number;y:number}){
  const x=clamp(Math.min(a.x,b.x)),y=clamp(Math.min(a.y,b.y))
  return {x,y,width:clamp(Math.max(a.x,b.x))-x,height:clamp(Math.max(a.y,b.y))-y}
}
export function moveBox(box:{x:number;y:number;width:number;height:number},dx:number,dy:number){
  return {...box,x:clamp(box.x+dx,0,1-box.width),y:clamp(box.y+dy,0,1-box.height)}
}
