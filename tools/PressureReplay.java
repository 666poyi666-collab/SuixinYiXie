package local.poyi.handnote;
import org.json.*;
import java.nio.file.*;
import java.util.*;
/** Local read-only pressure comparison. Each pair is a fixture path and its height
 * in 1000-page-width units. Never emits handwriting, filenames or coordinates. */
public final class PressureReplay {
 static ArrayList<Double> old=new ArrayList<>(),now=new ArrayList<>();
 static int count=0,points=0;
 static double p(ArrayList<Double>a,double q){return a.get((int)Math.ceil(a.size()*q)-1);}
 public static void main(String[] args)throws Exception{
  if(args.length==0||args.length%2!=0)throw new IllegalArgumentException("Expected pairs of path and height");
  for(int k=0;k<args.length;k+=2){
    Path file=Path.of(args[k]);
    JSONObject pages=new JSONObject(Files.readString(file)).getJSONObject("pages");
    double h=Double.parseDouble(args[k+1]);
    if(!Double.isFinite(h)||h<=0)throw new IllegalArgumentException("Invalid page height");
    for(String id:pages.keySet())for(Object o:pages.getJSONArray(id)){
      JSONObject s=(JSONObject)o;
      if(!InkV3Adapter.fountain(s))continue;
      JSONArray samples=s.getJSONArray("p");float w=s.getFloat("w");
      InkContact c=new InkContact(0,0,new PenProfile(PenProfile.Kind.FOUNTAIN,0,w,1).capture(2,h));
      for(int i=0;i<samples.length();i++){
        JSONArray p=samples.getJSONArray(i);
        c.accept(0,p.getLong(3),p.getDouble(0),p.getDouble(1),p.getDouble(2),p.optDouble(4),p.optDouble(5));
      }
      FountainV2.Geometry a=InkV3Adapter.build(samples,w,h,true),b=InkV3Adapter.build(c.samples,w,h,true);
      if(a.x.length!=b.x.length||!Arrays.equals(a.x,b.x)||!Arrays.equals(a.y,b.y))throw new AssertionError();
      count++;points+=a.x.length;
      for(int i=0;i<a.x.length;i++){
       if(i>0){old.add(Math.abs(a.width[i]-a.width[i-1])/w);now.add(Math.abs(b.width[i]-b.width[i-1])/w);}
      }
    }
  }
  System.out.println("strokes "+count+" geometry points "+points+" adjacent pairs "+old.size());
  if(old.isEmpty())throw new IllegalArgumentException("No eligible stroke segments");
  System.out.println("Adjacent width differences divided by configured width");
  for(ArrayList<Double> a:List.of(old,now)){
   System.out.print(a==old?"before ":"after  ");
   Collections.sort(a);System.out.printf(Locale.ROOT,"mean %.5f, median %.5f p95 %.5f p99 %.5f max %.5f changes>0.20 %d%n",a.stream().mapToDouble(d->d).average().getAsDouble(),p(a,.5),p(a,.95),p(a,.99),p(a,1),a.stream().filter(x->x>.20).count());
  }
 }
}
