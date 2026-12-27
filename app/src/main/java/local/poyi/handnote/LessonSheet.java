package local.poyi.handnote;

import android.app.AlertDialog;
import android.graphics.*;
import android.text.*;
import android.util.TypedValue;
import android.view.*;
import android.view.inputmethod.EditorInfo;
import android.widget.*;
import java.util.*;
import java.util.function.IntConsumer;
import static local.poyi.handnote.Ui.*;
import static local.poyi.handnote.R.drawable.*;

/** No submit action is associated with opening, scrolling, showing an answer or jumping to a PDF. */
final class LessonSheet {
    final LinearLayout root;
    private final Ui u;
    private final LessonRun run;
    private final StudyCard card;
    private final SubjectCatalog.Item item;
    private final int index,accent,soft,position,count;
    private final boolean paired,hasNext;
    private final LinearLayout body,foot;
    private final ScrollView scroll;
    private final IntConsumer step;
    private final Runnable visit,start,last,finish,retry,openSync,render;
    private PracticePad pad;
    private View answerAnchor;
    private AlertDialog dialog;
    LessonSheet(Ui ui,LessonRun run,SubjectCatalog data,Previews previews,int position,int count,boolean pendingNext,IntConsumer step,
                Runnable visit,Runnable start,Runnable last,Runnable finish,Runnable retry,Runnable openSync,Runnable render){
        this.u=ui;this.run=run;this.position=position;this.count=count;this.step=step;this.visit=visit;
        this.start=start;this.last=last;this.finish=finish;this.retry=retry;this.openSync=openSync;this.render=render;
        hasNext=position>=0?position+1<count:pendingNext;
        card=run.card;item=run.item;index=Math.max(0,Subjects.index(item.subject));
        accent=Subjects.color(index);soft=Subjects.tint(index);paired=run.practice&&u.width>=801;
        root=u.col();root.setBackgroundColor(PAPER);
        LinearLayout work=paired?u.row():u.col();
        LinearLayout study=u.col();
        int inset=paired?17:24;
        u.pad(study,inset,0);
        scroll=new ScrollView(u.c);scroll.setVerticalScrollBarEnabled(false);
        body=u.col();foot=u.col();
        scroll.addView(body,new FrameLayout.LayoutParams(-1,-2));
        if(run.loading||card==null){
            if(run.loading){root.setGravity(Gravity.CENTER);u.add(root,new ProgressBar(u.c),34,34);}
            else {
                root.setGravity(Gravity.CENTER);u.pad(root,22,0);
                u.add(root,paragraph(run.error,15,ERROR),-1,-2);u.gap(root,13);
                u.add(root,u.primary("重新读取",retry),142,44);
            }
            return;
        }
        LinearLayout header=u.row();
        u.add(header,u.icon(Subjects.GLYPHS[index],accent,0),19,19);u.gap(header,8);
        String where=item.kind+(item.page>0?"  ·  第 "+item.page+" 页":"");
        TextView title=u.text(where,13,accent,true);u.add(header,title,0,-1);
        if(run.practice){
            TextView stop=u.center("收起练习纸",13,BLUE,true);u.tap(stop,TINT,10,finish);u.pad(stop,10,0);
            u.add(header,stop,-2,35);
        }else if(position>=0){
            ImageView prev=u.button(ic_left,"上一项",()->step.accept(-1));
            ImageView next=u.button(ic_right,"下一项",()->step.accept(1));
            prev.setEnabled(position>0);prev.setAlpha(prev.isEnabled()?1:.32f);
            next.setEnabled(position+1<count);next.setAlpha(next.isEnabled()?1:.32f);
            u.add(header,prev,39,39);
            u.add(header,u.center((position+1)+" / "+count,13,SUB,true),-2,30);
            u.add(header,next,39,39);
        }
        u.add(study,header,-1,54);
        u.add(study,scroll,-1,0);
        boolean hasPractice=run.practice&&!run.submitting&&run.result==null;
        if(!hasPractice)banner();
        else {
            TextView heading=u.text(item.title,19,TEXT,true);heading.setMaxLines(2);
            add(heading);u.gap(body,12);
        }
        if(!run.error.isEmpty()){add(paragraph(run.error,14,ERROR));u.gap(body,10);}
        if(!run.mediaError.isEmpty()){add(paragraph(run.mediaError,14,ERROR));u.gap(body,10);}
        if(!run.submitting&&run.result==null)question(data,previews);
        if(run.submitting){
            u.gap(body,30);add(u.center("正在保存本次记录…",14,SUB,true));
        }else if(run.result!=null)success();
        else if(run.reviewInk){
            u.gap(body,14);add(paragraph("当前展示上次提交的练习，不会覆盖正在写的草稿。",14,SUB));
        }else actions();
        u.gap(body,15);
        u.add(study,foot,-1,-2);
        if(hasPractice){
            pad=new PracticePad(u,run);
            if(paired){
                u.add(work,study,Math.min(430,Math.max(345,Math.round(u.width*.383f))),-1);
                LinearLayout paper=u.col();u.pad(paper,11,10);paper.setBackgroundColor(RAIL);
                u.add(paper,pad.view,-1,-1);u.add(work,paper,0,-1);
            }else{
                u.add(work,study,-1,0);
                LinearLayout paper=u.col();u.pad(paper,8,6);paper.setBackgroundColor(RAIL);
                u.add(paper,pad.view,-1,-1);
                work.addView(paper,new LinearLayout.LayoutParams(-1,0,1.4f));
            }
        }else u.add(work,study,-1,-1);
        u.add(root,work,-1,0);
        if(run.revealed&&!run.reviewInk)showAnswer();
    }
    private void showAnswer(){
        if(answerAnchor==null)return;
        // Anchor the first line, also when the offline formula above it changes height after layout.
        final int[] last={-1};
        final boolean[] touched={false};
        scroll.setOnTouchListener((v,e)->{if(e.getActionMasked()==MotionEvent.ACTION_DOWN)touched[0]=true;return false;});
        Runnable update=()->{
            if(!touched[0]&&answerAnchor.isAttachedToWindow()&&last[0]!=answerAnchor.getTop()){
                last[0]=answerAnchor.getTop();
                scroll.scrollTo(0,Math.max(0,last[0]-u.d(16)));
            }
        };
        body.addOnLayoutChangeListener((v,l,t,r,b,ol,ot,or,ob)->{if(!touched[0])scroll.post(update);});
        scroll.post(update);
    }
    private void add(View v){u.add(body,v,-1,-2);}
    private View material(String source,int size,int color){
        TextView plain=paragraph(source,size,color);
        return FormulaBlock.needed(source)?new FormulaBlock(u,plain,source,size,color):plain;
    }
    private TextView paragraph(String source,int size,int color){
        TextView text=u.text("",size,color,false);
        text.setMaxLines(Integer.MAX_VALUE);text.setEllipsize(null);text.setIncludeFontPadding(true);
        text.setLineSpacing(u.d(5),1.09f);text.setTextIsSelectable(true);
        text.setText(LessonText.format(source,color));
        return text;
    }
    private void banner(){
        FrameLayout cardView=new FrameLayout(u.c);
        cardView.setBackground(u.shape(soft,18,0));cardView.setClipToOutline(true);
        cardView.addView(new LessonBanner(u,index),new FrameLayout.LayoutParams(-1,-1));
        LinearLayout text=u.col();text.setGravity(Gravity.CENTER_VERTICAL);
        boolean compact=run.picture!=null||run.revealed;
        int artSpace=u.width>=880?126:90;
        text.setPadding(u.d(19),u.d(8),u.d(artSpace),u.d(8));
        TextView title=u.text(item.title,compact?19:22,TEXT,true);title.setMaxLines(2);
        title.setAutoSizeTextTypeUniformWithConfiguration(15,compact?19:22,1,TypedValue.COMPLEX_UNIT_SP);
        title.setTooltipText(item.title);title.setLineSpacing(u.d(2),1);
        u.add(text,title,-1,-2);u.gap(text,7);
        String status=card.status.isEmpty()?item.subject+"  /  "+Subjects.HINTS[index]:card.status;
        TextView note=u.text(status,13,accent,false);note.setTooltipText(status);u.add(text,note,-1,24);
        cardView.addView(text,new FrameLayout.LayoutParams(-1,-1));
        u.add(body,cardView,-1,compact?82:98);u.gap(body,compact?12:16);
    }
    private void question(SubjectCatalog data,Previews previews){
        if(!card.hint.trim().isEmpty()){
            TextView hint=paragraph(card.hint,13,card.actions.isEmpty()?GOLD:SUB);add(hint);u.gap(body,11);
        }
        boolean pdf=item.path.toLowerCase(Locale.ROOT).endsWith(".pdf");
        if(pdf){
            PdfEntry local=data.resolve(item.path);
            LinearLayout preview=u.row();u.pad(preview,12,10);preview.setBackground(u.shape(RAIL,14,0));
            if(local!=null){
                ImageView page=new ImageView(u.c);page.setBackgroundColor(0xffffffff);
                page.setElevation(u.d(1));previews.bind(page,local,Math.max(0,item.page-1));
                u.add(preview,page,72,101);u.gap(preview,15);
            }
            LinearLayout words=u.col();
            TextView name=u.text(local==null?item.path:local.title,15,TEXT,true);name.setMaxLines(2);
            u.add(words,name,-1,-2);u.gap(words,6);
            u.add(words,u.text(local==null?"讲义还未同步":item.page==0?"打开讲义":"定位到第 "+item.page+" 页",13,local==null?GOLD:accent,true),-1,23);
            u.add(preview,words,0,-2);
            if(local!=null){u.add(preview,u.icon(ic_right,accent,0),21,21);preview.setOnClickListener(v->visit.run());u.press(preview);}
            add(preview);u.gap(body,14);
        }
        boolean compare=run.picture!=null&&run.solution!=null&&item.data.type.equals("image");
        if(compare){
            LinearLayout info=u.row();
            TextView tip=u.text(run.revealed?"原图  ·  "+card.answer:"先回想遮挡的部分",14,run.revealed?accent:SUB,run.revealed);
            u.add(info,tip,0,-1);u.gap(info,10);
            if(run.revealed){
                TextView again=u.center("再次遮挡",13,accent,true);
                u.tap(again,soft,10,()->{if(!run.locked()){run.revealed=false;render.run();}});
                u.add(info,again,87,35);
            }else u.add(info,u.text("轻点图片放大",12,FAINT,false),-2,-1);
            u.add(body,info,-1,37);
            picture(run.revealed?run.solution:run.picture,run.revealed?"答案图":"题图");
        }else if(!card.prompt.trim().isEmpty()&&!card.prompt.equals(item.path)){
            boolean shortCard=!run.revealed&&!pdf&&!run.practice&&run.picture==null&&card.prompt.length()<130&&run.hasAnswer();
            if(shortCard)u.gap(body,10);
            boolean word=(item.data.type.equals("word")||item.data.type.equals("reading"))&&card.prompt.length()<85;
            View text=material(card.prompt,word?23:run.practice?16:17,TEXT);
            if(word&&text instanceof TextView)((TextView)text).setTypeface(Typeface.create("serif",Typeface.NORMAL));
            if(shortCard){
                LinearLayout prompt=u.col();u.pad(prompt,19,14);prompt.setBackground(u.shape(RAIL,15,0));
                TextView caption=u.text(item.subject.equals("语文")?"背诵要求":item.subject.equals("英语")?"回想释义":"题面",12,accent,true);
                u.add(prompt,caption,-1,22);u.gap(prompt,5);u.add(prompt,text,-1,-2);add(prompt);
            }else add(text);
            u.gap(body,13);
        }
        if(!compare)picture(run.picture,"题图");
        if(card.canWrite&&run.previous!=null&&run.previous.length()>0&&!run.reviewInk&&run.revealed&&!run.practice){
            TextView history=u.center("查看上次提交的练习  ·  "+run.previous.length()+" 笔",13,BLUE,true);
            u.tap(history,TINT,12,last);u.add(body,history,-1,40);u.gap(body,12);
        }
        if(card.canWrite&&!run.practice){
            LinearLayout row=u.row();
            TextView startButton=softButton(run.strokes.length()==0?"在练习纸上重做":"继续重做  ·  "+run.strokes.length()+" 笔",start);
            u.add(row,startButton,0,44);
            add(row);u.gap(body,13);
        }
        if(run.revealed&&run.hasAnswer()&&!compare){
            u.divider(body,false);u.gap(body,14);
            TextView caption=u.text(answerLabel(),14,accent,true);answerAnchor=caption;
            u.add(body,caption,-1,26);
            u.gap(body,5);
            if(!card.answer.trim().isEmpty())add(material(card.answer,run.practice?15:16,TEXT));
            picture(run.solution,"答案图");u.gap(body,12);
        }
    }
    private void picture(Bitmap image,String label){
        if(image==null)return;
        ImageView picture=new ImageView(u.c);picture.setAdjustViewBounds(true);
        int screen=u.c.getResources().getConfiguration().screenHeightDp;
        int height=item.data.type.equals("image")?Math.min(376,Math.max(149,screen-372)):305;
        picture.setMaxHeight(u.d(height));picture.setScaleType(ImageView.ScaleType.FIT_CENTER);
        picture.setImageBitmap(image);picture.setContentDescription(label+"，轻点放大");
        picture.setOnClickListener(v->ZoomPicture.show(u,image,label));
        add(picture);u.gap(body,11);
    }
    private String answerLabel(){
        if(index==0)return "原文";
        if(index==2)return "释义与提示";
        if(index==5)return "核对知识点";
        return "答案与解析";
    }
    private TextView softButton(String text,Runnable onTap){
        TextView button=u.center(text,14,accent,true);
        u.tap(button,soft,12,onTap);u.press(button);return button;
    }
    private void actions(){
        List<StudyAction> rates=new ArrayList<>(),other=new ArrayList<>();
        for(StudyAction action:card.actions){
            if(action.rating)rates.add(action);
            else other.add(action);
        }
        boolean reveal=run.hasAnswer()&&!run.revealed;
        StudyAction note=null;
        for(StudyAction action:other)if("note".equals(action.id))note=action;
        if(note!=null)other.remove(note);
        final StudyAction annotate=note;
        if(!other.isEmpty()){
            u.gap(body,4);
            int cols=Math.min(other.size(),paired?2:3);
            for(int i=0;i<other.size();i+=cols){
                LinearLayout commands=u.row();
                for(int j=i;j<i+cols;j++){
                    if(j!=i)u.gap(commands,7);
                    if(j>=other.size()){u.add(commands,new Space(u.c),0,1);continue;}
                    StudyAction instruction=other.get(j);
                    TextView key=u.center(instruction.label,13,TEXT,true);
                    u.tap(key,SOFT,11,()->{
                        if(writing()||run.locked())return;
                        if(instruction.needsText)entry(instruction);
                        else run.submit(instruction,"");
                    });
                    u.add(commands,key,0,39);
                }
                add(commands);u.gap(body,7);
            }
        }
        if(!reveal&&annotate!=null){
            LinearLayout row=u.row();
            TextView noteKey=u.center("＋ 追加笔记",13,BLUE,true);
            u.tap(noteKey,TINT,13,()->{if(!writing()&&!run.locked())entry(annotate);});
            u.add(row,noteKey,114,39);add(row);u.gap(body,8);
        }
        if(!run.mediaError.isEmpty()){
            u.add(foot,softButton("重试加载插图",retry),-1,42);u.gap(foot,11);return;
        }
        if(reveal){
            String text=index==0?"背完了，核对原文":index==5?"揭晓答案":index==2?"查看释义":"查看答案与解析";
            TextView btn=u.primary(text,()->{
                if(writing())return;
                run.revealed=true;
                // Keep the current paper and pen viewport mounted during answer reveal.
                if(pad==null){render.run();return;}
                u.divider(body,false);u.gap(body,14);
                answerAnchor=u.text(answerLabel(),14,accent,true);
                u.add(body,answerAnchor,-1,26);
                if(!card.answer.trim().isEmpty())add(material(card.answer,15,TEXT));
                picture(run.solution,"答案图");u.gap(body,12);
                foot.removeAllViews();ratings(rates);
                showAnswer();
            });
            LinearLayout bar=u.row();
            if(annotate!=null){
                LinearLayout edit=u.row();u.pad(edit,10,0);
                u.add(edit,u.icon(ic_pencil,SUB,1),19,19);u.gap(edit,6);
                u.add(edit,u.text("追加笔记",13,SUB,true),-2,-1);
                u.tap(edit,SOFT,12,()->{if(!writing()&&!run.locked())entry(annotate);});u.add(bar,edit,-2,43);
                u.gap(bar,9);
            }
            u.add(bar,new Space(u.c),0,1);
            u.surface(btn,blend(accent,0xff101834,dark?.48f:index==4?.27f:.12f),12,0);u.press(btn);
            btn.setAutoSizeTextTypeUniformWithConfiguration(11,14,1,TypedValue.COMPLEX_UNIT_SP);
            u.add(bar,btn,paired?162:u.width<840?177:222,44);
            u.gap(foot,6);u.add(foot,bar,-1,44);u.gap(foot,14);
        }else if(!rates.isEmpty())ratings(rates);
        else if(run.revealed) {
            TextView close=softButton("收起"+answerLabel(),()->{if(!writing()){run.revealed=false;render.run();}});
            u.add(foot,close,-1,42);u.gap(foot,14);
        }
    }
    private void ratings(List<StudyAction> rates) {
        if(rates.isEmpty())return;
        u.divider(foot,false);
        LinearLayout cap=u.row();
        u.add(cap,u.text("本次表现",13,TEXT,true),0,-1);
        u.add(cap,u.text("点选后记录",12,SUB,false),-2,-1);
        u.add(foot,cap,-1,33);
        LinearLayout row=u.row();
        for(int i=0;i<rates.size();i++) {
            StudyAction action=rates.get(i);
            if(i!=0)u.gap(row,6);
            int color=action.id.startsWith("result:")?accent:i==0?ERROR:i==rates.size()-1?GREEN:i==1&&rates.size()>3?GOLD:BLUE;
            TextView grade=u.center(action.label,14,color,true);
            grade.setAutoSizeTextTypeUniformWithConfiguration(10,14,1,TypedValue.COMPLEX_UNIT_SP);
            u.tap(grade,blend(PAPER,color,dark?.17f:.09f),12,()->{
                if(!writing()&&!run.locked())run.submit(action,"");
            });
            u.press(grade);u.add(row,grade,0,44);
        }
        u.add(foot,row,-1,44);u.gap(foot,13);
    }
    private void entry(StudyAction action){
        if(dialog!=null&&dialog.isShowing())return;
        LinearLayout wrap=u.col();u.pad(wrap,18,12);
        EditText edit=new EditText(u.c);edit.setGravity(Gravity.TOP);
        edit.setTextSize(15);edit.setTextColor(TEXT);edit.setHintTextColor(FAINT);
        edit.setHint(action.hint);edit.setBackground(u.shape(SOFT,12,0));u.pad(edit,12,12);
        edit.setText(run.text);edit.setSelection(edit.length());
        if(action.id.equals("paper")){edit.setSingleLine(true);edit.setImeOptions(EditorInfo.IME_ACTION_DONE);}
        u.add(wrap,edit,-1,action.id.equals("paper")?60:138);
        dialog=new AlertDialog.Builder(u.c).setTitle(action.label).setView(wrap)
            .setNegativeButton("取消",null).setPositiveButton("保存",null).create();
        dialog.setOnShowListener(ev->{
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v->{
                String value=edit.getText().toString().trim();
                if(value.isEmpty()){edit.setError("请填写内容");return;}
                dialog.dismiss();run.text=value;run.submit(action,value);
            });
            edit.requestFocus();
        });
        u.showDialog(dialog,412);
    }
    private void success(){
        LinearLayout block=u.col();block.setGravity(Gravity.CENTER);
        ImageView done=u.icon(ic_check,GREEN,11);done.setBackground(u.shape(blend(PAPER,GREEN,.1f),28,0));
        u.add(block,done,53,53);u.gap(block,12);
        u.add(block,u.center("本次记录已保存",19,TEXT,true),-1,30);
        TextView detail=u.center(run.result.card.status,14,SUB,false);detail.setMaxLines(2);
        u.add(block,detail,-1,39);
        TextView sync=u.center("核对电脑收件状态",13,BLUE,true);u.tap(sync,0,12,openSync);
        u.add(block,sync,-2,45);
        u.gap(body,8);add(block);u.gap(body,12);
        LinearLayout row=u.row();u.add(row,softButton("返回本项",retry),0,44);
        if(hasNext){u.gap(row,10);u.add(row,u.primary("下一项",()->step.accept(1)),0,44);}
        u.add(foot,row,-1,44);u.gap(foot,14);
    }
    boolean writing(){return pad!=null&&pad.ink.writing();}
    void pause(){if(pad!=null)pad.ink.cancelInteraction();}
    void refreshPad(){if(pad!=null)pad.refresh();}
    void dispose(){if(dialog!=null)dialog.dismiss();if(pad!=null)pad.dispose();}
}
