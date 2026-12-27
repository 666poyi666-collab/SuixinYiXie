package local.poyi.handnote;

import java.util.*;

/** Stable across view rebuilds. Document IDs distinguish identical file names. */
final class LibraryModel {
    final List<PdfEntry> all=new ArrayList<>(), shown=new ArrayList<>(), history=new ArrayList<>();
    final Map<String,Integer> folders=new TreeMap<>();
    final Set<String> stars=new HashSet<>();
    final Map<String,Long> times=new HashMap<>();
    String category="", query="";
    int sort;
    int row, inset;
    boolean populated;

    void replace(List<PdfEntry> entries,Map<String,?> saved) {
        all.clear(); all.addAll(entries); folders.clear(); times.clear(); stars.clear();
        for(PdfEntry e:all) {
            folders.merge(e.folder,1,Integer::sum);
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
            if(category.startsWith("/") && !category.equals("/"+e.folder)) continue;
            shown.add(e);
        }
        Comparator<PdfEntry> byTime=Comparator.<PdfEntry>comparingLong(e->times.getOrDefault(e.id,0L)).reversed();
        history.sort(byTime);
        if(sort==1 || category.equals("@recent")) shown.sort(byTime);
        else if(sort==2) shown.sort((a,b)->Long.compare(b.modified,a.modified));
        else shown.sort((a,b)->a.title.compareToIgnoreCase(b.title));
    }
}
