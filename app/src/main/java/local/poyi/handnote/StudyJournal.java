package local.poyi.handnote;

import com.google.gson.*;
import java.io.*;
import java.util.*;
import java.util.regex.*;
import static local.poyi.handnote.StudyJson.*;

/** One immutable UTF-8 file per action. An interrupted upload, fork or unrelated receipt cannot advance a card. */
final class StudyJournal {
    static final String ROOT="随心一写/学习收件", OUT=ROOT+"/提交", ACK=ROOT+"/回执";
    private static final Pattern FILE=Pattern.compile("([0-9a-f]{64})\\.json");
    private static final Pattern RECEIPT=Pattern.compile("([0-9a-f]{64})\\.(received|applied|conflict)\\.json");
    private final StudyIO io;
    private final Map<String,Entry> cache=new HashMap<>();
    private final Map<String,String> verifiedReceipts=new HashMap<>();
    private Map<String,List<Entry>> byCard=new HashMap<>();
    private Set<String> blocked=new HashSet<>();
    private volatile StudyStats stats=new StudyStats(0,0,0,0,0);
    static final class Entry {
        final String digest, key, parent, intent;
        final JsonObject event;
        final boolean ink;
        String state="";
        String stamp;
        Entry(String digest,JsonObject e) {
            this.digest=digest;
            key=str(e,"type")+"/"+str(e,"target"); parent=str(e,"previous");
            intent=str(e,"intent"); ink=e.has("ink");
            e.remove("ink"); // large evidence is read on demand
            event=e;
        }
    }
    StudyJournal(StudyIO io) { this.io=io; }
    StudyStats stats() { return stats; }
    List<Entry> history(String key) { return byCard.getOrDefault(key,Collections.emptyList()); }
    boolean blocked(String key) { return blocked.contains(key); }
    String head(String key) {
        List<Entry> list=history(key);
        return list.isEmpty()?"":list.get(list.size()-1).digest;
    }

    private JsonObject checked(String digest) throws IOException {
        String raw=io.read(OUT+"/"+digest+".json",MAX_EVENT);
        if(!digest.equals(hash(raw))) throw new IllegalArgumentException("记录内容校验失败");
        JsonObject e=parse(raw).getAsJsonObject();
        if(num(e,"schema")!=1||when(str(e,"at"))==Long.MAX_VALUE||str(e,"type").isEmpty()||
                str(e,"target").isEmpty()||str(e,"action").isEmpty()||!str(e,"previous").matches("(?:[a-f0-9]{64})?")||
                !str(e,"intent").matches("[a-f0-9]{64}")) throw new IllegalArgumentException("记录版本不兼容");
        return e;
    }
    String evidence(String key) throws IOException {
        List<Entry> history=history(key);
        for(int n=history.size()-1;n>=0;n--) if(history.get(n).ink) {
            try {
                JsonObject e=checked(history.get(n).digest);
                return obj(e,"ink").getAsJsonArray("strokes").toString();
            } catch(RuntimeException invalid) { throw new IOException("手写证据不完整"); }
        }
        return "[]";
    }
    StudyStats refresh() throws IOException {
        Map<String,List<Entry>> all=new HashMap<>();
        Set<String> seen=new HashSet<>();
        int invalid=0;
        for(String name:io.list(OUT)) {
            Matcher m=FILE.matcher(name);
            if(!m.matches()) { if(name.endsWith(".json")) invalid++; continue; }
            String digest=m.group(1);
            Entry e=cache.get(digest);
            String stamp=io.stamp(OUT+"/"+name);
            if(e==null||stamp==null||!stamp.equals(e.stamp)) {
                try { e=new Entry(digest,checked(digest)); }
                catch(RuntimeException bad) { invalid++; continue; }
                e.stamp=stamp;
                cache.put(digest,e);
            }
            e.state="";
            seen.add(digest);
            all.computeIfAbsent(e.key,k->new ArrayList<>()).add(e);
        }
        if(!seen.containsAll(cache.keySet())) throw new IOException("有已提交记录暂不可见，请检查同步后重试");
        for(String name:io.list(ACK)) {
            Matcher m=RECEIPT.matcher(name);
            if(!m.matches()) { if(name.endsWith(".json")) invalid++; continue; }
            Entry e=cache.get(m.group(1));
            if(e==null) { invalid++; continue; }
            String state=m.group(2);
            try {
                String stamp=io.stamp(ACK+"/"+name);
                if(stamp==null||!stamp.equals(verifiedReceipts.get(name))) {
                    String text=io.read(ACK+"/"+name,16384);
                    JsonObject ack=parse(text).getAsJsonObject();
                    if(num(ack,"schema")!=1||!e.digest.equals(str(ack,"event"))||!state.equals(str(ack,"status"))||
                            when(str(ack,"at"))==Long.MAX_VALUE) { invalid++; continue; }
                    if(stamp!=null) verifiedReceipts.put(name,stamp);
                }
                if(state.equals("applied")||(!e.state.equals("applied")&&
                        (e.state.isEmpty()||state.equals("conflict")))) e.state=state;
            } catch(RuntimeException bad) { invalid++; }
        }
        Map<String,List<Entry>> sorted=new HashMap<>();
        Set<String> conflicts=new HashSet<>();
        int received=0, applied=0, rejected=0;
        for(Map.Entry<String,List<Entry>> group:all.entrySet()) {
            String key=group.getKey();
            Map<String,List<Entry>> next=new HashMap<>();
            for(Entry e:group.getValue()) next.computeIfAbsent(e.parent,k->new ArrayList<>()).add(e);
            List<Entry> chain=new ArrayList<>();
            String last="";
            while(next.containsKey(last)&&next.get(last).size()==1) {
                Entry e=next.remove(last).get(0);
                if(e.state.equals("conflict")) break;
                chain.add(e); last=e.digest;
                if(e.state.equals("applied")) applied++;
                if(!e.state.isEmpty()) received++;
            }
            int remainder=group.getValue().size()-chain.size();
            if(remainder>0) { conflicts.add(key); rejected+=remainder; }
            sorted.put(key,chain);
        }
        byCard=sorted; blocked=conflicts;
        return stats=new StudyStats(seen.size(),received,applied,rejected,invalid);
    }
}
