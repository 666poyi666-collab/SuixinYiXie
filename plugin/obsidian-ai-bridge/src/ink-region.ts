export interface InkRegion { x0: number; y0: number; x1: number; y1: number }
export interface Stroke { id?: string; p: number[][] }

// Count center lines crossing the box, even when both samples are outside it.
// Coordinates are PDF Ink normalized page coordinates, not screen pixels.
function intersects(a: number[], b: number[], box: InkRegion): boolean {
  let lo = 0, hi = 1;
  for (let axis = 0; axis < 2; axis++) {
    const lower = axis === 0 ? box.x0 : box.y0;
    const upper = axis === 0 ? box.x1 : box.y1;
    const delta = b[axis] - a[axis];
    if (delta === 0) {
      if (a[axis] < lower || a[axis] > upper) return false;
    } else {
      const u = (lower - a[axis]) / delta, v = (upper - a[axis]) / delta;
      lo = Math.max(lo, Math.min(u, v));
      hi = Math.min(hi, Math.max(u, v));
      if (hi < lo) return false;
    }
  }
  return true;
}

export function regionInfo(strokes: Stroke[], box?: InkRegion) {
  // Overlapping bands are spatial evidence, never an answer classifier.
  // A center line that spans several bands contributes to each of them.
  const bands = Array.from({length:10}, () => 0);
  for (const {p} of strokes) {
    let top = Infinity, bottom = -Infinity;
    for (const [,y] of p) {top=Math.min(top,y);bottom=Math.max(bottom,y);}
    if (top > 1 || bottom < 0) continue;
    for (let n=Math.min(9,Math.max(0,Math.floor(top*10))); n<=Math.min(9,Math.floor(bottom*10)); n++)
      bands[n]++;
  }
  if (!box) return {inkVerticalBands:bands};
  if (![box.x0, box.x1, box.y0, box.y1].every(x => Number.isFinite(x) && x >= 0 && x <= 1)
      || box.x0 >= box.x1 || box.y0 >= box.y1) {
    throw Object.assign(new Error("[ink_region] 区域应为归一化的左上角和右下角。"), {inkCode:"ink_region"});
  }
  let strokeCount = 0, dotCount = 0;
  for (const {p} of strokes) {
    if (p.some((b,i) => intersects(p[i - 1] ?? b, b, box))) {
      strokeCount++;
      if (p.every(a => a[0] === p[0][0] && a[1] === p[0][1])) dotCount++;
    }
  }
  return {inkVerticalBands:bands, inkRegion: {...box, strokeCount, dotCount, method: "sample-centerline"}};
}
