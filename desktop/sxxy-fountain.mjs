// Private compatibility build only. No mutation of incoming v3 records.
export function matches(s) {
  return s.engine===2 && s.input===2 && s.t==="pen" && s.penProfile==="android";
}
export function sxxy(s,h) {
  const w=Number.isFinite(s.w)&&s.w>0&&s.w<=1000?s.w:1.5, min=.2*w;
  const raw=s.p.map(([x,y,p,t],i)=>[x*1000,y*h,Number.isFinite(p)?Math.max(0,Math.min(1,p)):.6,t??i*8]);
  const points=[], xs=[],ys=[],rs=[], outline=[], bbox=[Infinity,Infinity,-Infinity,-Infinity];
  const dist=(a,b)=>Math.hypot(a[0]-b[0],a[1]-b[1]);
  let time=-1;
  for(let j=0;j<raw.length;j++) {
    const p=raw[j], prev=points.at(-1), next=raw[j+1];
    if(!Number.isFinite(p[0]+p[1])||p[3]<time)continue;
    time=p[3];
    if(prev && next && dist(prev,p)>220 && p[3]-prev[3]<=16 && next[3]>=p[3] &&
        next[3]-p[3]<=16 && dist(next,prev)<24)continue;
    if(prev && dist(prev,p)<1e-8) {
      if(p[2]>prev[2])points[points.length-1]=p;
    } else points.push(p);
  }
  const n=points.length;
  const fade=t=>t>=1?0:1-t*t*(3-2*t);
  for(let i=0;i<n;i++) {
    const p=points[i],a=points[i-1],b=points[i+1],d=a?dist(a,p):0;
    let x=p[0],y=p[1];
    const v=1-.3*Math.atan(.06*Math.max(0,d-3)), slow=d>1&&d<=11?1+.4*(1-d/11):1;
    let width=Math.max(min,Math.min(1.4*w,Math.max(min,w*p[2])*v*slow));
    if(n>=5) {
      const span=Math.min(8,(n-1)*.3);
      width*=1-.12*fade(i/span);
      width*=1-.22*fade((n-1-i)/span);
    }
    if(a&&b&&((x-a[0])*(b[0]-x)+(y-a[1])*(b[1]-y))/(d*dist(p,b))>=.3) {
      const span=Math.min(i,n-1-i,5);
      let u=0,v=0,total=0;
      for(let j=Math.max(-4,-span);j<=span;j++) {
        const wt=span+1-Math.abs(j);
        u+=wt*points[i+j][0];v+=wt*points[i+j][1];total+=wt;
      }
      const dx=u/total-x,dy=v/total-y;
      const f=Math.min(.75,1.25/Math.max(1e-9,Math.hypot(dx,dy)));
      x+=f*dx;y+=f*dy;
    }
    const r=Math.max(min,width)/2;
    xs.push(x);ys.push(y);rs.push(r);
    bbox[0]=Math.min(bbox[0],x-r);bbox[1]=Math.min(bbox[1],y-r);
    bbox[2]=Math.max(bbox[2],x+r);bbox[3]=Math.max(bbox[3],y+r);
    outline.push([x,y,r]);
    if(i) {
      const X=xs[i-1],Y=ys[i-1],q=rs[i-1],len=Math.hypot(x-X,y-Y);
      if(len<1e-9)continue;
      const nx=(y-Y)/len,ny=(X-x)/len;
      outline.push([X+nx*q,Y+ny*q,x+nx*r,y+ny*r,x-nx*r,y-ny*r,X-nx*q,Y-ny*q]);
    }
  }
  return {xs,ys,rs,bbox,dot:n===1,sxxyOutline:outline};
}

export function paintOutline(sink,outline) {
  for(const part of outline) {
    if(part.length===3) {
      const [x,y,r]=part;
      sink.moveTo(x+r,y);sink.arc(x,y,r,0,2*Math.PI);
    } else {
      sink.moveTo(part[0],part[1]);
      for(let k=2;k<8;k+=2)sink.lineTo(part[k],part[k+1]);
    }
    sink.closePath();
  }
}
