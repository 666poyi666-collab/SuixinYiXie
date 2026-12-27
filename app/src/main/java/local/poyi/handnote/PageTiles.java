package local.poyi.handnote;

import java.util.ArrayList;

/**
 * Page-local geometry and book-wide storage. Only the UI thread touches the lists.
 * The worker gets an immutable Tile and a cancellation flag, never a moving viewport.
 */
final class PageTiles<T> {
    static final int SIDE=512, PAD=2;
    static final int MAX_ENTRIES=128, MAX_IN_FLIGHT=2, MAX_NEIGHBORS=6;
    static final long MAX_TILE_BYTES=4L*(SIDE+2*PAD)*(SIDE+2*PAD);
    private static final int MAX_LAG=48;

    static final class Tile {
        final int side, col, row, width, height, dx, dy;
        final float scale, left, top, right, bottom;
        Tile(float scale,int side,int col,int row,int pageWidth,int pageHeight) {
            this.scale=scale;this.side=side;this.col=col;this.row=row;
            int x=col*side,y=row*side;
            // Integer offsets in the same virtual raster on every pan. The gutter
            // supplies bilinear samples, but never belongs to two painted cores.
            dx=PAD-x;dy=PAD-y;
            width=Math.min(side,(int)Math.ceil(pageWidth*scale)-x)+2*PAD;
            height=Math.min(side,(int)Math.ceil(pageHeight*scale)-y)+2*PAD;
            left=x/scale;top=y/scale;
            right=Math.min(pageWidth,(x+side)/scale);
            bottom=Math.min(pageHeight,(y+side)/scale);
        }
        boolean intersects(float l,float t,float r,float b) {
            return left<r && top<b && right>l && bottom>t;
        }
        // Use a common pixel origin. Absorb touch-coordinate roundoff at a half
        // pixel so a nominal integer pan cannot jump an extra display pixel.
        private static int snap(float origin){return Math.round(origin+1f/1024);}
        float imageX(float x,float zoom){return zoom==scale?snap(x)-dx:x-dx*(zoom/scale);}
        float imageY(float y,float zoom){return zoom==scale?snap(y)-dy:y-dy*(zoom/scale);}
    }

    static final class Job {
        final Tile tile;
        final int prefix;
        volatile boolean cancelled;
        Job(Tile tile,int prefix){this.tile=tile;this.prefix=prefix;}
    }

    static final class Entry<T> {
        final PageTiles<T> owner;
        final Tile tile;
        final T image;
        final int bytes;
        int prefix;
        long lastUse;
        Entry(PageTiles<T> owner,Job job,T image,int bytes) {
            this.owner=owner;tile=job.tile;prefix=job.prefix;
            this.image=image;this.bytes=bytes;
        }
    }

    /** Reserve working space even for cancelled jobs awaiting asynchronous disposal. */
    static final class Cache<T> {
        final long limit;
        private final ArrayList<Entry<T>> entries=new ArrayList<>();
        private long clock,used;
        private int pending;
        Cache(long bytes) {limit=Math.max(0,bytes-MAX_IN_FLIGHT*MAX_TILE_BYTES);}
        long allocatedBound(){return used+pending*MAX_TILE_BYTES;}

        private void remove(int i) {
            // Published images may still be held by a hardware display list.
            // Drop ownership, never mutate or recycle them under the renderer.
            used-=entries.remove(i).bytes;
        }

        private boolean fits(Entry<T> old,long bytes,boolean visible) {
            long total=used+bytes-(old==null?0:old.bytes);
            int n=entries.size()+(old==null?1:0);
            if(total<=limit && n<=MAX_ENTRIES)return true;
            for(int i=0;i<entries.size();i++) {
                Entry<T> e=entries.get(i);
                if(e==old || e.owner.priority(e.tile)>=(visible?3:1))continue;
                total-=e.bytes;n--;
                if(total<=limit && n<=MAX_ENTRIES)return true;
            }
            return false;
        }

        private boolean put(Entry<T> next,Entry<T> old) {
            Tile tile=next.tile;
            boolean visible=next.owner.visible(tile);
            if(!fits(old,next.bytes,visible))return false;
            if(old!=null)remove(entries.indexOf(old));
            while(used+next.bytes>limit || entries.size()>=MAX_ENTRIES) {
                int victim=-1,best=visible?3:1;
                long oldest=Long.MAX_VALUE;
                for(int i=0;i<entries.size();i++) {
                    Entry<T> e=entries.get(i);
                    int rank=e.owner.priority(e.tile);
                    if(rank<best || (victim>=0 && rank==best && e.lastUse<oldest)) {
                        victim=i;best=rank;oldest=e.lastUse;
                    }
                }
                remove(victim);
            }
            int i=entries.size();
            while(i>0 && entries.get(i-1).tile.scale>tile.scale)i--;
            entries.add(i,next);used+=next.bytes;next.lastUse=++clock;
            return true;
        }
    }

    private final Cache<T> cache;
    private final int width,height;
    private float left,top,right,bottom;
    private int viewWidth,viewHeight,side;
    private double density;
    private float resolution;
    private int x0,y0,x1,y1,cols,rows;
    private boolean complete;
    private Job pending;

    PageTiles(Cache<T> cache,int width,int height) {
        this.cache=cache;this.width=width;this.height=height;
    }

    // Size the grid once per view size. A pan can straddle one extra row and
    // column. Prefer fewer PDF renders, then the best density that actually fits.
    private void chooseGrid(int w,int h) {
        if(viewWidth==w && viewHeight==h)return;
        viewWidth=w;viewHeight=h;side=SIDE;density=0;
        if(cache.limit<4*MAX_TILE_BYTES) {
            density=Math.sqrt(cache.limit/(4.0*w*h));
            return;
        }
        for(int s=SIDE;s>=256 && density<1;s-=16) {
            int capacity=(int)Math.min(MAX_ENTRIES,cache.limit/(4L*(s+2*PAD)*(s+2*PAD)));
            for(int across=2;across<=capacity/2;across++) {
                double fit=Math.min((across-1.0)*s/w,(capacity/across-1.0)*s/h);
                if(fit>density){density=fit;side=s;}
            }
        }
    }

    void move(float x,float y,float zoom,int viewWidth,int viewHeight) {
        resolution=0;
        if(Float.isFinite(x) && Float.isFinite(y) && Float.isFinite(zoom)
                && zoom>1 && viewWidth>0 && viewHeight>0) {
            left=Math.max(0,-x/zoom);top=Math.max(0,-y/zoom);
            right=Math.min(width,(viewWidth-x)/zoom);bottom=Math.min(height,(viewHeight-y)/zoom);
            if(left<right && top<bottom) {
                // The full page preview already has one sample per page pixel.
                // Bound even pathological view sizes independently of page length.
                chooseGrid(viewWidth,viewHeight);
                // Use the actual page-to-display ratio. Rounding to a zoom bucket
                // would force a second filtering pass even on a stationary page.
                float s=density>=1?zoom:(float)(zoom*density);
                if(s>1 && Math.max(width,height)*(double)s<Integer.MAX_VALUE-SIDE) {
                    cols=(int)Math.ceil(width*s/(double)side);
                    rows=(int)Math.ceil(height*s/(double)side);
                    x0=(int)(left*s/side);y0=(int)(top*s/side);
                    x1=Math.min(cols,(int)Math.ceil(right*s/side));
                    y1=Math.min(rows,(int)Math.ceil(bottom*s/side));
                    if((long)(x1-x0)*(y1-y0)<=MAX_ENTRIES)resolution=s;
                }
            }
        }
        if(pending!=null && !wanted(pending.tile))pending.cancelled=true;
        int hits=0;
        for(int i=0;i<size();i++) {
            Entry<T> e=cache.entries.get(i);
            if(e.owner==this && visible(e.tile)) {
                if(current(e.tile))hits++;
                e.lastUse=++cache.clock;
            }
        }
        complete=active() && hits==(x1-x0)*(y1-y0);
    }

    boolean active(){return resolution>0;}
    boolean busy(){return pending!=null;}
    boolean full(){return cache.pending>=MAX_IN_FLIGHT;}
    int size(){return cache.entries.size();}

    private boolean visible(Tile tile) {
        return active() && tile.intersects(left,top,right,bottom);
    }
    private boolean near(int col,int row) {
        // One adjacent strip, no speculative diagonals or distant whole-page requests.
        if((col<x0 || col>=x1) && (row<y0 || row>=y1))return false;
        float s=resolution,margin=side*.5f;
        return col*side<right*s+margin && row*side<bottom*s+margin
                && (col+1)*side>left*s-margin && (row+1)*side>top*s-margin;
    }
    private boolean current(Tile tile) {
        return tile.scale==resolution && tile.side==side;
    }
    private boolean wanted(Tile tile) {
        return current(tile) && near(tile.col,tile.row);
    }
    private int priority(Tile tile) {
        if(visible(tile))return current(tile)?3:complete?0:2;
        return wanted(tile)?1:0;
    }

    // Lower resolution fallbacks first, the requested level last. As soon as the
    // viewport is complete there is no need to upload or sample any other level.
    Entry<T> drawable(int index,boolean exact) {
        Entry<T> e=cache.entries.get(index);
        if(e.owner!=this || (!exact && complete) || exact!=current(e.tile)
                || !visible(e.tile))return null;
        return e;
    }

    private Entry<T> find(int col,int row) {
        for(int i=0;i<size();i++) {
            Entry<T> e=cache.entries.get(i);
            if(e.owner==this && current(e.tile) && e.tile.col==col && e.tile.row==row)return e;
        }
        return null;
    }

    /** Missing visible cores, then visible ink refreshes, then a few nearby cores. */
    Job begin(int prefix) {
        if(!active() || busy() || full())return null;
        int best=3,bx=-1,by=-1,neighbors=0;
        double distance=Double.MAX_VALUE;
        float cx=(left+right)*.5f*resolution/side,cy=(top+bottom)*.5f*resolution/side;
        complete=true;
        for(int row=Math.max(0,y0-1);row<Math.min(rows,y1+1);row++) {
            for(int col=Math.max(0,x0-1);col<Math.min(cols,x1+1);col++) {
                boolean visible=col>=x0 && row>=y0 && col<x1 && row<y1;
                if(!visible && !near(col,row))continue;
                Entry<T> e=find(col,row);
                if(!visible && e!=null){neighbors++;continue;}
                if(e!=null && e.prefix==prefix)continue;
                if(visible && e==null)complete=false;
                int rank=!visible?2:e==null?0:1;
                double dx=col+.5-cx,dy=row+.5-cy,d=dx*dx+dy*dy;
                if(rank<best || (rank==best && d<distance)) {
                    bx=col;by=row;best=rank;distance=d;
                }
            }
        }
        if(bx<0 || (best==2 && neighbors>=MAX_NEIGHBORS))return null;
        Tile tile=new Tile(resolution,side,bx,by,width,height);
        if(!cache.fits(find(bx,by),4L*tile.width*tile.height,best!=2))return null;
        cache.pending++;
        return pending=new Job(tile,prefix);
    }

    boolean publish(Job job,T image,int bytes,int prefix) {
        if(job!=pending || job.cancelled || !wanted(job.tile) || image==null
                || bytes<=0 || bytes>MAX_TILE_BYTES || job.prefix>prefix || prefix-job.prefix>MAX_LAG)return false;
        return cache.put(new Entry<>(this,job,image,bytes),find(job.tile.col,job.tile.row));
    }

    void finish(Job job) {
        if(job==pending){pending=null;cache.pending--;}
    }

    /** Appends outside a core (including its sampling gutter) cost no new raster. */
    void advance(int from,int to,float l,float t,float r,float b) {
        for(int i=size()-1;i>=0;i--) {
            Entry<T> e=cache.entries.get(i);
            if(e.owner!=this)continue;
            float pad=PAD/e.tile.scale;
            if(e.prefix==from && !e.tile.intersects(l-pad,t-pad,r+pad,b+pad))e.prefix=to;
            if(to-e.prefix>MAX_LAG){cache.remove(i);complete=false;}
        }
    }

    void suspend() {
        resolution=0;
        if(pending!=null)pending.cancelled=true;
    }

    void clear() {
        complete=false;
        if(pending!=null)pending.cancelled=true;
        for(int i=size()-1;i>=0;i--)if(cache.entries.get(i).owner==this)cache.remove(i);
    }
}
