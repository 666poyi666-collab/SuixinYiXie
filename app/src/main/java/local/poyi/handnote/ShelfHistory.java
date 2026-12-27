package local.poyi.handnote;

import java.util.*;

/** Per-grant identity history. No inference from a file name, count or size. */
final class ShelfHistory {
    static final class Mark {
        String id,path,hash,parent;
        long size,time;
        boolean ink,ambiguous;
        List<String> previous=new ArrayList<>();
        Mark(){}
        Mark(PdfEntry e,String sha,boolean hasInk){
            id=e.id;parent=e.parentId;path=e.path;size=e.bytes;time=e.modified;hash=sha;ink=hasInk;
        }
        boolean matches(PdfEntry e){
            return e.id.equals(id)&&size>0&&e.bytes==size&&time>0&&e.modified==time;
        }
    }
    final Map<String,Mark> marks=new LinkedHashMap<>();
    static final class Result {
        final Map<String,String> movedIds=new HashMap<>();
        final Map<String,PdfEntry> aliases=new HashMap<>();
        final List<String> warnings=new ArrayList<>();
        final Set<String> duplicateAliases=new HashSet<>();
        void warn(PdfEntry e,String issue){
            e.hold=issue;warnings.add(e.path+" · "+issue);
        }
    }
    Result reconcile(List<PdfEntry> entries,Map<String,String> hashes,Set<String> ink,Set<String> drafts){
        return reconcile(entries,hashes,ink,drafts,Collections.emptySet());
    }
    Result reconcile(List<PdfEntry> entries,Map<String,String> hashes,Set<String> ink,Set<String> drafts,Set<String> mismatch){
        Result result=new Result();
        Map<String,Integer> counts=new HashMap<>(),paths=new HashMap<>();
        Map<String,List<Mark>> missing=new HashMap<>();
        Set<Long> unknownInk=new HashSet<>();
        Set<String> live=new HashSet<>();
        for(PdfEntry e:entries){
            live.add(e.path);paths.merge(e.path,1,Integer::sum);
            String hash=hashes.get(e.path);
            if(hash!=null)counts.merge(hash,1,Integer::sum);
        }
        for(Mark old:marks.values())if(!live.contains(old.path)){
            if(old.hash!=null)missing.computeIfAbsent(old.hash,k->new ArrayList<>()).add(old);
            else if(old.ink||drafts.contains(old.path))unknownInk.add(old.size);
        }
        for(PdfEntry e:entries){
            String sha=hashes.get(e.path);
            boolean paired=ink.contains(e.path);
            Mark before=marks.get(e.path);
            e.hold="";
            if(mismatch.contains(e.path)){
                result.warn(e,"新旧目录的笔迹内容不同，请先核对两份文件");continue;
            }
            if(paths.get(e.path)>1){result.warn(e,"同一路径存在多份讲义，请先核对");continue;}
            if(before!=null&&before.hash!=null&&sha!=null&&!before.hash.equals(sha)){
                if(before.ink||paired||drafts.contains(before.path)){
                    result.warn(e,"原路径的 PDF 内容已更换，请先在电脑核对笔迹");continue;
                }
                before=null;
            }
            List<Mark> from=sha==null?null:missing.get(sha);
            if(before==null&&!paired&&unknownInk.contains(e.bytes)){
                result.warn(e,"原讲义尚未完成核对，等待配套笔迹或恢复原路径");continue;
            }
            if(from!=null&&before==null){
                if(from.size()!=1||counts.get(sha)!=1||from.get(0).ambiguous){
                    result.warnings.add(e.path+" · 有相同内容的副本，未继承旧位置");
                    if(!paired&&from.stream().anyMatch(m->m.ink))e.hold="有多个可能的笔迹来源，请先核对";
                    continue;
                }
                Mark old=from.get(0);
                if(drafts.contains(old.path)){
                    result.warn(e,"旧位置有本机草稿，先恢复原路径并保存");continue;
                }
                if(old.ink&&!paired){
                    result.warn(e,"等待同目录的原笔迹，先在电脑核对 PDF 和笔迹是否一同移动");continue;
                }
                before=old;
                marks.remove(old.path);
            }
            if(before!=null&&before.ink&&!paired){
                result.warn(e,"笔迹文件暂未到达，已暂停打开以保护原笔迹");continue;
            }
            Mark next=new Mark(e,sha,paired);
            next.ambiguous=sha!=null&&counts.get(sha)>1;
            if(before!=null){
                next.previous.addAll(before.previous);
                if(!before.path.equals(e.path)&&!next.previous.contains(before.path))next.previous.add(before.path);
                next.previous.remove(e.path);
                if(!before.id.equals(e.id)&&sha!=null&&sha.equals(before.hash))result.movedIds.put(before.id,e.id);
            }
            marks.put(e.path,next);
            for(String path:next.previous)if(!live.contains(path)){
                if(result.aliases.put(path,e)!=null)result.duplicateAliases.add(path);
            }
        }
        for(String p:result.duplicateAliases)result.aliases.remove(p);
        return result;
    }
}
