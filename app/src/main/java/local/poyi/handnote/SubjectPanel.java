package local.poyi.handnote;

import android.content.Context;
import android.text.*;
import android.view.*;
import android.view.inputmethod.*;
import android.widget.*;
import java.util.*;
import java.util.concurrent.Executor;
import java.util.function.Consumer;
import static local.poyi.handnote.Ui.*;
import static local.poyi.handnote.R.drawable.*;

/** A split learning desk on the shelf and a context drawer inside an open PDF. */
final class SubjectPanel implements LessonRun.Listener {
    static final class State {
        String subject="数学",kind="全部",query="",context="";
        int position,nextAfterSubmit=-1;
        boolean open,detail,initialized;
        LessonRun lesson;
        void reset(){
            open=detail=initialized=false;subject="数学";kind="全部";query=context="";position=0;
            if(lesson!=null)lesson.listener=null;lesson=null;
        }
    }
    final FrameLayout root;
    private final Ui u;
    private final State state;
    private final Executor io;
    private final Consumer<SubjectCatalog.Item> openPage;
    private final Runnable openSync;
    private final Previews previews;
    private final LinearLayout sheet,top,tabs,split,sidebar,filters,summary;
    private final FrameLayout detail,stage;
    private final HorizontalScrollView strip;
    private final EditText search;
    private final ImageView clear;
    private final ListView list;
    private final TextView empty,label,brand;
    private final TextView desktop;
    private final Rows adapter=new Rows();
    private final boolean wide;
    private StudyStore store;
    private SubjectCatalog data;
    private List<SubjectCatalog.Item> items=Collections.emptyList();
    private String path="";
    private int page,accent,soft,index;
    private boolean binding;
    private LessonSheet lessonSheet;
    private final Runnable filterDelay=this::doSearch;
    private void doSearch(){change(()->{state.position=0;resetLesson();filter(true);});}
    SubjectPanel(Ui ui,State s,Executor io,Previews previews,Consumer<SubjectCatalog.Item> select,Runnable sync,Consumer<String> plugin) {
        u=ui;state=s;this.io=io;openPage=select;openSync=sync;this.previews=previews;wide=u.width>=803;
        root=new FrameLayout(u.c);root.setVisibility(View.GONE);root.setBackgroundColor(0x45101d38);
        root.setOnClickListener(v->hide());
        sheet=u.col();sheet.setClickable(true);sheet.setBackgroundColor(PAPER);sheet.setElevation(u.d(10));
        root.addView(sheet,new FrameLayout.LayoutParams(-1,-1,Gravity.START));
        top=u.row();u.pad(top,10,0);
        u.add(top,u.button(ic_back,"收起学科中心",this::back),42,42);
        brand=u.text("学科中心",18,TEXT,true);u.pad(brand,8,0);u.add(top,brand,131,-1);
        tabs=u.row();u.add(top,tabs,0,44);
        desktop=u.center("电脑插件",13,BLUE,true);
        u.label(desktop,"打开电脑插件");
        u.tap(desktop,0,11,()->change(()->{keyboard();plugin.accept(state.subject);}));
        u.add(top,desktop,78,40);
        u.add(top,u.button(ic_cloud,"同步中心",openSync),42,42);
        u.add(sheet,top,-1,58);u.divider(sheet,false);
        split=u.row();u.add(sheet,split,-1,0);
        sidebar=u.col();sidebar.setBackgroundColor(RAIL);u.pad(sidebar,12,0);
        u.add(split,sidebar,Math.min(372,Math.max(304,Math.round(u.width*.334f))),-1);
        summary=u.row();u.pad(summary,4,0);
        u.add(sidebar,summary,-1,72);
        LinearLayout find=u.row();find.setBackground(u.shape(PAPER,13,LINE));find.setPadding(u.d(12),0,0,0);
        u.add(find,u.icon(ic_search,SUB,0),18,18);u.gap(find,8);
        search=new EditText(u.c);search.setBackground(null);search.setPadding(0,0,0,0);search.setSingleLine();
        search.setTextSize(13);search.setTextColor(TEXT);search.setHintTextColor(FAINT);
        search.setImeOptions(EditorInfo.IME_ACTION_SEARCH);
        search.setOnEditorActionListener((v,a,e)->{keyboard();return true;});
        u.add(find,search,0,-1);
        clear=u.button(ic_close,"清除关键词",()->search.setText(""));u.pad(clear,12,12);
        u.add(find,clear,40,40);u.add(sidebar,find,-1,40);
        search.addTextChangedListener(new TextWatcher(){
            public void beforeTextChanged(CharSequence text,int start,int before,int after){}
            public void onTextChanged(CharSequence text,int start,int before,int after){}
            public void afterTextChanged(Editable text){
                clear.setVisibility(text.length()==0?View.GONE:View.VISIBLE);
                if(binding||!state.open)return;
                state.query=text.toString();
                if(!state.query.isEmpty()&&state.kind.equals("本页")){state.kind="全部";categories();}
                root.removeCallbacks(filterDelay);root.postDelayed(filterDelay,120);
            }
        });
        strip=new HorizontalScrollView(u.c);strip.setHorizontalScrollBarEnabled(false);
        filters=u.row();strip.addView(filters,new FrameLayout.LayoutParams(-2,-1));
        LinearLayout selection=u.row();u.add(selection,strip,0,53);
        ImageView more=u.icon(ic_down,SUB,8);u.label(more,"全部资料分类");
        u.tap(more,0,10,()->{
            Ui.Menu menu=u.new Menu();
            for(int n=0;n<filters.getChildCount();n++)if(filters.getChildAt(n) instanceof TextView) {
                String kind=((TextView)filters.getChildAt(n)).getText().toString();
                menu.item(0,kind,state.kind.equals(kind),()->choose(kind));
            }
            menu.show(more,162);
        });
        u.add(selection,more,34,38);u.add(sidebar,selection,-1,53);
        label=u.text("",12,SUB,false);u.pad(label,5,0);u.add(sidebar,label,-1,26);
        label.setOnClickListener(v->{
            if(data==null||data.errors.isEmpty())return;
            u.showDialog(new android.app.AlertDialog.Builder(u.c).setTitle("未读入的资料")
                    .setMessage(TextUtils.join("\n",data.errors.subList(0,Math.min(12,data.errors.size()))))
                    .setPositiveButton("关闭",null).create(),438);
        });
        stage=new FrameLayout(u.c);u.add(sidebar,stage,-1,0);
        empty=u.center("",14,SUB,false);empty.setMaxLines(3);empty.setLineSpacing(u.d(6),1f);
        stage.addView(empty,new FrameLayout.LayoutParams(-1,-1));
        list=new ListView(u.c);list.setAdapter(adapter);list.setDivider(null);
        list.setSelector(android.R.color.transparent);list.setVerticalScrollBarEnabled(false);
        list.setOnItemClickListener((a,v,i,id)->{
            if(i<0||i>=items.size())return;
            keyboard();state.position=list.getFirstVisiblePosition();SubjectCatalog.Item item=items.get(i);
            change(()->{
                if(docked()&&item.kind.equals("讲义")){visit(item);return;}
                state.detail=true;arrange();select(item);
            });
        });
        stage.addView(list,new FrameLayout.LayoutParams(-1,-1));
        u.gap(sidebar,6);
        detail=new FrameLayout(u.c);detail.setBackgroundColor(PAPER);
        u.add(split,detail,0,-1);
        sheet.addOnLayoutChangeListener((v,l,t,r,b,ol,ot,or,ob)->{
            boolean shortWindow=b-t<u.d(395);
            summary.setVisibility(shortWindow?View.GONE:View.VISIBLE);
            label.setVisibility(shortWindow?View.GONE:View.VISIBLE);
        });
        sheet.setFocusableInTouchMode(true);
    }
    private void keyboard(){
        ((InputMethodManager)u.c.getSystemService(Context.INPUT_METHOD_SERVICE)).hideSoftInputFromWindow(root.getWindowToken(),0);
        search.clearFocus();
    }
    private boolean docked(){return !path.isEmpty()&&!state.detail;}
    private boolean practice(){return state.lesson!=null&&state.lesson.practice;}
    private boolean sideBySide(){return wide&&!docked()&&!practice();}
    private void arrange(){
        boolean drawer=docked(),full=state.detail&&!sideBySide();
        int width=drawer?u.d(Math.min(401,u.width-30)):-1;
        if(sheet.getLayoutParams().width!=width){
            sheet.getLayoutParams().width=width;sheet.requestLayout();
        }
        brand.setVisibility(drawer||u.width<720?View.GONE:View.VISIBLE);
        boolean pluginReady=u.c instanceof MainActivity && ((MainActivity)u.c).hasPlugin(state.subject);
        desktop.setVisibility(pluginReady&&!practice()?View.VISIBLE:View.GONE);
        desktop.setText(drawer?"插件":"电脑插件");
        desktop.getLayoutParams().width=u.d(drawer?46:78);
        if(full)brand.setText(practice()?"独立重做":"学习卡片");else brand.setText("学科中心");
        sidebar.setVisibility(full?View.GONE:View.VISIBLE);
        detail.setVisibility(sideBySide()||full?View.VISIBLE:View.GONE);
        sidebar.getLayoutParams().width=drawer||!wide?-1:u.d(Math.min(372,Math.max(304,Math.round(u.width*.334f))));
        sidebar.requestLayout();
        buildTabs();
    }
    void show(SubjectCatalog catalog,StudyStore source,String location,int physical,boolean match) {
        data=catalog;store=source;path=location;page=physical;
        String context=path+"#"+page;
        if(match){
            state.detail=false;
            if(!path.isEmpty()){
                String s=catalog.subject(path);
                if(!s.isEmpty())state.subject=s;
                state.kind=catalog.filter(state.subject,"本页","",path,page).isEmpty()?"全部":"本页";
                state.query="";state.position=0;state.initialized=true;
            }else if(!state.initialized||state.kind.equals("本页")){
                state.kind=preferred(state.subject);state.initialized=true;
            }
        }
        state.context=context;state.open=true;
        root.setVisibility(View.VISIBLE);arrange();bind();
        if(match)u.appear(sheet,true);
    }
    private String preferred(String subject){
        if(!data.filter(subject,"待复习","","",0).isEmpty()) return "待复习";
        String[] types={"排期","错题","词族","笔记","轮次","整卡"};
        String first=types[Math.max(0,Subjects.index(subject))];
        if(data.kinds(subject).contains(first))return first;
        for(SubjectCatalog.Item i:data.groups.get(subject))if(!i.kind.equals("讲义"))return i.kind;
        return "全部";
    }
    private void bind(){
        binding=true;search.setText(state.query);search.setSelection(state.query.length());binding=false;
        String[] tips={"搜索篇名、作者或段落","搜索题号、错题或笔记","搜索单词、词族或阅读","搜索讲义或笔记","搜索知识点、轮次或题目","搜索导图、章节或题目"};
        search.setHint(tips[index]);
        categories();filter(true);
    }
    private void buildTabs(){
        tabs.removeAllViews();
        index=Math.max(0,Subjects.index(state.subject));accent=Subjects.color(index);soft=Subjects.tint(index);
        boolean symbols=wide&&!docked();
        for(int n=0;n<SubjectCatalog.SUBJECTS.length;n++){
            String subject=SubjectCatalog.SUBJECTS[n];boolean active=index==n;
            LinearLayout group=u.row();group.setGravity(Gravity.CENTER);
            int color=active?accent:SUB;
            if(symbols){
                u.add(group,u.icon(Subjects.GLYPHS[n],active?accent:FAINT,0),19,19);u.gap(group,6);
            }
            u.add(group,u.center(subject,docked()?13:14,color,active),-2,-1);
            u.tap(group,0,11,()->{
                if(subject.equals(state.subject))return;
                change(()->{
                    keyboard();resetLesson();state.subject=subject;state.kind=preferred(subject);state.query="";
                    state.detail=false;state.position=0;arrange();bind();
                });
            });
            u.surface(group,active?soft:0,11,docked()?1:4);group.setSelected(active);
            u.label(group,subject);u.add(tabs,group,0,42);
        }
    }
    private void categories(){
        summary.removeAllViews();filters.removeAllViews();
        ImageView glyph=u.icon(Subjects.GLYPHS[index],accent,9);
        glyph.setBackground(u.shape(soft,15,0));u.add(summary,glyph,42,42);u.gap(summary,10);
        LinearLayout words=u.col();u.add(words,u.text(state.subject,19,TEXT,true),-1,27);
        u.add(words,u.text(Subjects.HINTS[index],12,SUB,false),-1,20);u.add(summary,words,0,-2);
        int due=data.filter(state.subject,"待复习","","",0).size();
        if(due>0){
            TextView tag=u.center(due+" 待复习",12,accent,true);
            u.tap(tag,soft,12,()->choose("待复习"));u.pad(tag,9,0);u.add(summary,tag,-2,32);
        }
        List<String> kinds=new ArrayList<>(data.kinds(state.subject));
        String[][] order={{"排期","篇目","分段"},{"错题","题卡","记忆卡","笔记"},{"词族","单词","阅读词汇","阅读"},
            {"笔记","讲义"},{"轮次","练习","学习"},{"遮挡","整卡","加练","分支","错题"}};
        String[] priority=order[index];
        for(int n=priority.length-1;n>=0;n--)if(kinds.remove(priority[n]))kinds.add(2,priority[n]);
        if(!path.isEmpty()&&!data.filter(state.subject,"本页","",path,page).isEmpty())kinds.add(0,"本页");
        if(!kinds.contains(state.kind))state.kind="全部";
        for(String kind:kinds){
            boolean on=kind.equals(state.kind);
            TextView btn=u.center(kind,13,on?accent:SUB,on);btn.setSelected(on);
            u.tap(btn,on?soft:0,10,()->choose(kind));u.pad(btn,11,0);
            u.add(filters,btn,-2,34);u.gap(filters,3);
            if(on)strip.post(()->{if(btn.getParent()==filters)strip.scrollTo(Math.max(0,btn.getLeft()-(strip.getWidth()-btn.getWidth())/2),0);});
        }
    }
    private void choose(String kind){
        change(()->{
            keyboard();resetLesson();state.kind=kind;state.position=0;
            if(!state.query.isEmpty()){binding=true;state.query="";search.setText("");binding=false;}
            categories();filter(true);
        });
    }
    private void filter(boolean openFirst) {
        items=data.filter(state.subject,state.kind,state.query,path,page);
        label.setText((state.kind.equals("本页")?"第 "+page+" 页  ·  ":"")+items.size()+" 项"+
                (data.errors.isEmpty()?"":"    ·    "+data.errors.size()+" 项资料待检查"));
        label.setTextColor(data.errors.isEmpty()?SUB:GOLD);
        empty.setText(items.isEmpty()?state.query.isEmpty()?state.kind.equals("待复习")?"暂无到期复习\n可切换到全部资料":"这里暂时没有资料\n请检查仓库同步":"没有找到匹配的内容":"");
        adapter.notifyDataSetChanged();
        list.setSelection(Math.max(0,Math.min(state.position,items.size()-1)));
        if(openFirst){
            if(state.lesson!=null){state.lesson.listener=this;changed();}
            else if(sideBySide()&&!items.isEmpty())select(items.get(0));
            else if(items.isEmpty())blank();
        }
    }
    private void blank(){
        detail.removeAllViews();
        LinearLayout box=u.col();box.setGravity(Gravity.CENTER);
        ImageView icon=u.icon(Subjects.GLYPHS[index],accent,23);
        icon.setBackground(u.shape(soft,34,0));u.add(box,icon,98,98);u.gap(box,14);
        u.add(box,u.center(state.subject+"  ·  "+Subjects.HINTS[index],20,TEXT,true),-1,38);
        u.add(box,u.center(state.query.isEmpty()?"从左侧切换资料分类":"换个关键词试试",14,SUB,false),-1,30);
        detail.addView(box,new FrameLayout.LayoutParams(-1,-1));
    }
    private void select(SubjectCatalog.Item item) {
        resetLesson();
        state.nextAfterSubmit=-1;
        state.lesson=new LessonRun(store,item,io);state.lesson.listener=this;state.lesson.open();
        adapter.notifyDataSetChanged();changed();
    }
    private void resetLesson(){
        if(lessonSheet!=null){lessonSheet.dispose();lessonSheet=null;}
        if(state.lesson!=null)state.lesson.listener=null;
        state.lesson=null;
    }
    private void change(Runnable next){
        root.removeCallbacks(filterDelay);
        if(state.lesson==null){next.run();return;}
        if(lessonSheet!=null&&lessonSheet.writing())return;
        if(state.lesson.submitting){inform("正在保存这次记录");return;}
        state.lesson.afterDraft(next);
    }
    void pause(){
        if(lessonSheet!=null)lessonSheet.pause();
        if(state.lesson!=null)state.lesson.persist();
    }
    void detach(){
        root.removeCallbacks(filterDelay);pause();
        if(state.open)state.position=list.getFirstVisiblePosition();
        if(lessonSheet!=null)lessonSheet.dispose();
        if(state.lesson!=null)state.lesson.listener=null;
    }
    void back(){
        if(practice()){practice(false,false);return;}
        if(state.detail&&(!wide||!path.isEmpty())){
            change(()->{
                resetLesson();state.detail=false;arrange();categories();filter(false);keyboard();
            });
        }else hide();
    }
    void hide(){change(this::dismiss);}
    private void dismiss(){
        state.position=list.getFirstVisiblePosition();keyboard();root.removeCallbacks(filterDelay);
        resetLesson();state.open=false;state.detail=false;root.setVisibility(View.GONE);
    }
    void visit(SubjectCatalog.Item item){
        change(()->{
            if(data.resolve(item.path)==null){inform("找不到对应的本机讲义，请检查同步与文件名");return;}
            dismiss();openPage.accept(item);
        });
    }
    private void practice(boolean open,boolean previous){
        change(()->{
            if(state.lesson==null)return;
            state.detail=true;state.lesson.practice=open;state.lesson.reviewInk=previous;
            arrange();changed();
        });
    }
    private void step(int offset){
        if(state.lesson==null)return;
        int n=items.indexOf(state.lesson.item);
        int next=n<0&&offset>0?state.nextAfterSubmit:n+offset;
        if(next<0||next>=items.size())return;
        SubjectCatalog.Item destination=items.get(next);
        change(()->{
            state.detail=true;
            resetLesson();arrange();
            select(destination);
            if(next<list.getFirstVisiblePosition()||next>list.getLastVisiblePosition()-1)
                list.setSelection(Math.max(0,next-1));
        });
    }
    @Override public void inform(String message){
        Toast.makeText(u.c,message,Toast.LENGTH_SHORT).show();
    }
    @Override public void changed(){
        if(!state.open||state.lesson==null)return;
        if(lessonSheet!=null)lessonSheet.dispose();
        detail.removeAllViews();
        LessonRun run=state.lesson;
        if(run.result!=null){
            if(run.practice){run.practice=false;run.reviewInk=false;arrange();}
            categories();
            int old=items.indexOf(run.item);
            state.position=Math.max(0,list.getFirstVisiblePosition());
            filter(false);
            if(old>=0&&!items.contains(run.item))state.nextAfterSubmit=Math.min(items.size()-1,old);
        }
        int at=items.indexOf(run.item);
        lessonSheet=new LessonSheet(u,run,data,previews,at,items.size(),state.nextAfterSubmit>=0,this::step,
                ()->visit(run.item),()->practice(true,false),()->practice(true,true),
                ()->practice(false,false),()->change(()->select(run.item)),openSync,this::changed);
        detail.addView(lessonSheet.root,new FrameLayout.LayoutParams(-1,-1));
        adapter.notifyDataSetChanged();
        if(!run.loading&&!run.submitting)u.appear(lessonSheet.root,false);
    }
    @Override public void draft(){if(lessonSheet!=null)lessonSheet.refreshPad();}
    private final class Row extends LinearLayout {
        final ImageView type;
        final TextView title,info;
        final LinearLayout line;
        final ImageView open;
        Row(){
            super(u.c);setOrientation(VERTICAL);u.pad(this,0,3);
            line=u.row();u.pad(line,10,9);
            type=u.icon(ic_page,SUB,7);u.add(line,type,34,34);u.gap(line,9);
            LinearLayout labels=u.col();
            title=u.text("",14,TEXT,true);info=u.text("",12,SUB,false);
            u.add(labels,title,-1,24);u.add(labels,info,-1,21);
            u.add(line,labels,0,45);
            open=u.icon(ic_right,FAINT,6);u.add(line,open,26,28);
            u.add(this,line,-1,65);
        }
        void bind(SubjectCatalog.Item item) {
            boolean current=state.lesson!=null&&state.lesson.item==item&&detail.getVisibility()==View.VISIBLE;
            boolean due=item.data.status.due<=data.clock.millis()&&item.data.issue.isEmpty();
            int tint=current?accent:due?GOLD:SUB;
            type.setImageResource(due?ic_clock:item.kind.equals("讲义")?ic_page:item.kind.contains("错题")?ic_pencil:Subjects.GLYPHS[index]);
            type.setColorFilter(tint);type.setBackground(u.shape(current?PAPER:due?blend(PAPER,GOLD,.09f):SOFT,11,0));
            String status=data.status(item);
            String hint=status.isEmpty()?item.detail:status;
            if(item.page>0)hint="第 "+item.page+" 页"+(status.isEmpty()?"":" · "+status);
            String note=hint.isEmpty()||hint.equals(item.kind)?item.kind:item.kind+"  ·  "+hint;
            title.setText(item.title);title.setTextColor(current?accent:TEXT);
            info.setText(note);info.setTextColor(SUB);open.setColorFilter(current?accent:FAINT);
            line.setBackground(u.shape(current?soft:PAPER,14,current?blend(PAPER,accent,.23f):0));
            setContentDescription(item.title+"，"+note);setActivated(current);
        }
    }
    private final class Rows extends BaseAdapter {
        public int getCount(){return items.size();}
        public Object getItem(int n){return items.get(n);}
        public long getItemId(int i){return i;}
        public View getView(int i,View old,ViewGroup parent){
            Row row=old instanceof Row?(Row)old:new Row();row.bind(items.get(i));return row;
        }
    }
}
