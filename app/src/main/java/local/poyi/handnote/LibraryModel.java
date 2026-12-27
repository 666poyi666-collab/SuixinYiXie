package local.poyi.handnote;

import java.util.*;

/** Stable across view rebuilds. Document IDs distinguish identical file names. */
final class LibraryModel {
    final List<PdfEntry> all=new ArrayList<>(), shown=new ArrayList<>(), history=new ArrayList<>();
    final Map<String,Integer> folders=new TreeMap<>();
    final Map<String,Integer> branches=new TreeMap<>();
    static String up(String path){
        int slash=path.lastIndexOf('/');
        return slash<=0?"":path.substring(0,slash);
    }
    String parent(){return category.startsWith("/")?up(category):"";}
    Map<String,Integer> children(){
        Map<String,Integer> items=new TreeMap<>();
        if(category.startsWith("/"))for(Map.Entry<String,Integer> entry:branches.entrySet()){
            String key=entry.getKey();
            if(up(key).equals(category))items.put(key,entry.getValue());
        }
        return items;
    }
    void update(List<PdfEntry> entries,Map<String,?> saved,Map<String,PdfEntry> moved){
        // Keep the selected folder if all of its direct books relocated together.
        String destination=null;
        if(category.length()>1&&category.startsWith("/")){
            for(PdfEntry old:all)if(("/"+old.parentPath()).equals(category)){
                PdfEntry next=moved.get(old.path);
                if(next==null){destination=null;break;}
                String newFolder="/"+next.parentPath();
                if(destination!=null&&!destination.equals(newFolder)){destination=null;break;}
                destination=newFolder;
            }
        }
        String filter=category, text=query;
        int anchor=row,offset=inset;
        replace(entries,saved);
        if(!branches.containsKey(filter)&&destination!=null)filter=destination;
        while(filter.startsWith("/")&&!branches.containsKey(filter))filter=up(filter);
        category=filter;query=text;row=anchor;inset=offset;apply();
    }
    final Set<String> stars=new HashSet<>();
    final Map<String,Long> times=new HashMap<>();
    String category="", query="";
    int sort;
    int row, inset;
    boolean populated;

    void replace(List<PdfEntry> entries,Map<String,?> saved) {
        all.clear(); all.addAll(entries); folders.clear(); branches.clear(); times.clear(); stars.clear();
        for(PdfEntry e:all) {
            Object mode=saved.get("annot:"+e.id);
            e.annotationMode=mode instanceof Integer?(Integer)mode:e.defaultMode();
            String key="/"+e.parentPath();
            folders.merge(e.parentPath().isEmpty()?"":e.folder,1,Integer::sum);
            for(String k=key;!k.isEmpty();k=up(k))branches.merge(k,1,Integer::sum);
            if(Boolean.TRUE.equals(saved.get("star:"+e.id))) stars.add(e.id);
            Object at=saved.get("at:"+e.id);
            if(at instanceof Long) times.put(e.id,(Long)at);
            else if(e.id.equals(saved.get("lastId"))) times.put(e.id,1L);
        }
        row=inset=0; category=query=""; populated=true;
        apply();
    }
    void apply() {
        history.clear(); shown.clear();
        String needle=query.trim().toLowerCase(Locale.ROOT);
        for(PdfEntry e:all) {
            if(times.containsKey(e.id)) history.add(e);
            if(!needle.isEmpty() && !e.path.toLowerCase(Locale.ROOT).contains(needle)) continue;
            if(category.equals("@stars") && !stars.contains(e.id)) continue;
            if(category.equals("@recent") && !times.containsKey(e.id)) continue;
            if(category.startsWith("/") && !(category.equals("/")?e.parentPath().isEmpty():
                    ("/"+e.path).startsWith(category+"/")))continue;
            shown.add(e);
        }
        Comparator<PdfEntry> byTime=Comparator.<PdfEntry>comparingLong(e->times.getOrDefault(e.id,0L)).reversed();
        history.sort(byTime);
        if(sort==1 || category.equals("@recent")) shown.sort(byTime);
        else if(sort==2) shown.sort((a,b)->Long.compare(b.modified,a.modified));
        else shown.sort((a,b)->a.title.compareToIgnoreCase(b.title));
    }
}
