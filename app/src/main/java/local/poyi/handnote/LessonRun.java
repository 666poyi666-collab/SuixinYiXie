package local.poyi.handnote;

import android.graphics.*;
import android.os.Handler;
import android.os.Looper;
import java.io.IOException;
import java.util.ArrayDeque;
import java.util.concurrent.Executor;
import org.json.*;

/** One card, retained across orientation changes. The serial queue never uses a mutable UI cursor. */
final class LessonRun {
    interface Listener {
        void changed();
        void draft();
        void inform(String message);
    }
    final StudyStore store;
    final SubjectCatalog.Item item;
    private final Executor io;
    private final Handler ui=new Handler(Looper.getMainLooper());
    Listener listener;
    StudyCard card;
    StudyResult result;
    Bitmap picture,solution;
    JSONArray strokes=new JSONArray(),previous;
    final ArrayDeque<JSONArray> undo=new ArrayDeque<>(), redo=new ArrayDeque<>();
    boolean loading,submitting,revealed,practice,reviewInk;
    String error="",draftError="",text="",mediaError="";
    private int edits,written;
    private boolean saving;
    private Runnable leave;
    private final Runnable delayed=this::persist;
    LessonRun(StudyStore store,SubjectCatalog.Item item,Executor io){
        this.store=store;this.item=item;this.io=io;
    }
    private static String reason(Throwable e){
        return e instanceof IOException&&e.getMessage()!=null?e.getMessage():"资料暂时无法读取，请检查同步状态";
    }
    private Bitmap image(String key)throws IOException{
        if(key.isEmpty())return null;
        byte[] raw=store.image(key);
        if(raw==null||raw.length==0)throw new IOException("插图尚未同步");
        BitmapFactory.Options options=new BitmapFactory.Options();
        options.inJustDecodeBounds=true;BitmapFactory.decodeByteArray(raw,0,raw.length,options);
        if(options.outWidth<=0||options.outHeight<=0)throw new IOException("无法识别插图");
        options.inJustDecodeBounds=false;options.inSampleSize=1;
        while(Math.max(options.outWidth,options.outHeight)/options.inSampleSize>2400)options.inSampleSize*=2;
        Bitmap value=BitmapFactory.decodeByteArray(raw,0,raw.length,options);
        if(value==null)throw new IOException("插图格式无法读取");
        return value;
    }
    void open(){
        if(loading||submitting)return;
        loading=true;error="";mediaError="";
        io.execute(()->{
            try{
                StudyCard read=store.open(item);
                JSONArray local=read.canWrite?store.readDraft(read):new JSONArray();
                JSONArray older=read.canWrite?store.lastInk(read):null;
                Bitmap prompt=null,answer=null;
                String failure="";
                try{prompt=image(read.image);answer=image(read.answerImage);}
                catch(Exception|OutOfMemoryError e){failure=reason(e);}
                String issue=failure;Bitmap front=prompt,back=answer;
                ui.post(()->{
                    card=read;strokes=local;previous=older;loading=false;
                    picture=front;solution=back;mediaError=issue;
                    if(listener!=null)listener.changed();
                });
            }catch(Exception|OutOfMemoryError e){
                ui.post(()->{loading=false;error=reason(e);if(listener!=null)listener.changed();});
            }
        });
    }
    boolean dirty(){return written!=edits;}
    boolean locked(){return submitting||leave!=null||reviewInk;}
    boolean hasAnswer(){return card!=null&&(!card.answer.trim().isEmpty()||!card.answerImage.isEmpty());}
    void changed(JSONArray page,boolean remember){
        if(card==null||!card.canWrite||locked()||result!=null)return;
        if(remember){
            if(undo.size()>=48)undo.removeFirst();
            undo.addLast(strokes);redo.clear();
        }
        strokes=page;edits++;draftError="";
        ui.removeCallbacks(delayed);ui.postDelayed(delayed,360);
        if(listener!=null)listener.draft();
    }
    void history(boolean forward){
        ArrayDeque<JSONArray> from=forward?redo:undo,to=forward?undo:redo;
        if(from.isEmpty()||locked()||result!=null)return;
        to.addLast(strokes);changed(from.removeLast(),false);
    }
    void append(JSONObject stroke){
        JSONArray next=new JSONArray();
        for(int i=0;i<strokes.length();i++)next.put(strokes.opt(i));
        next.put(stroke);changed(next,true);
    }
    void persist(){
        ui.removeCallbacks(delayed);
        if(saving||!dirty()||card==null||!card.canWrite||submitting)return;
        saving=true;
        int captured=edits;
        JSONArray copy=strokes;
        io.execute(()->{
            try{
                store.saveDraft(card,copy);
                ui.post(()->{
                    saving=false;written=captured;draftError="";
                    if(listener!=null)listener.draft();
                    if(dirty())persist();
                    else if(leave!=null){Runnable next=leave;leave=null;next.run();}
                });
            }catch(Exception|OutOfMemoryError e){
                ui.post(()->{
                    saving=false;draftError=reason(e);leave=null;
                    if(listener!=null){listener.draft();listener.inform(draftError);}
                });
            }
        });
    }
    void afterDraft(Runnable next){
        if(submitting||leave!=null)return;
        if(!dirty()){next.run();return;}
        leave=next;persist();
    }
    void submit(StudyAction action,String entry){
        if(card==null||!card.actions.contains(action)||submitting||locked()||result!=null)return;
        if(action.rating && (hasAnswer()&&!revealed||!mediaError.isEmpty()))return;
        if(action.needsText&&entry.trim().isEmpty()){
            if(listener!=null)listener.inform("请先填写内容");
            return;
        }
        afterDraft(()->{
            submitting=true;error="";
            if(listener!=null)listener.changed();
            JSONArray attempt=strokes;
            io.execute(()->{
                try{
                    StudyResult saved=card.canWrite&&action.rating
                            ?store.save(card,action,entry,0L,attempt):store.save(card,action,entry,0L);
                    ui.post(()->{
                        submitting=false;result=saved;
                        if(listener!=null){listener.changed();listener.inform(saved.message);}
                    });
                }catch(Exception|OutOfMemoryError e){
                    ui.post(()->{
                        submitting=false;error=reason(e);
                        if(listener!=null){listener.changed();listener.inform(error);}
                    });
                }
            });
        });
    }
}
