package local.poyi.handnote;

import android.app.AlertDialog;
import android.content.Context;
import android.text.*;
import android.view.*;
import android.view.inputmethod.*;
import android.widget.*;
import java.util.*;
import java.util.function.Consumer;
import static local.poyi.handnote.Ui.*;
import static local.poyi.handnote.R.drawable.*;

final class SubjectPanel {
    static final class State {
        String subject="数学", kind="全部", query="", context="";
        int position;
        boolean open;
        void reset(){subject="数学"; kind="全部"; query=context=""; position=0; open=false;}
    }
    final FrameLayout root;
    private final LinearLayout tabs,filters;
    private final HorizontalScrollView strip;
    private final ImageView clear;
    private final EditText search;
    private final TextView summary;
    private final ListView list;
    private final Ui u;
    private final State state;
    private SubjectCatalog data;
    private String path;
    private int page;
    private List<SubjectCatalog.Item> items=Collections.emptyList();
    private boolean binding;
    SubjectPanel(Ui ui,State s,Consumer<SubjectCatalog.Item> select) {
        u=ui; state=s;
        root=new FrameLayout(u.c); root.setBackgroundColor(0x360d1635); root.setOnClickListener(v->hide());
        root.setVisibility(View.GONE);
        TextView footer=u.text("浏览和打开题目不会修改学习进度",12,SUB,false);
        LinearLayout sheet=new LinearLayout(u.c) {
            @Override protected void onMeasure(int w,int h) {
                // Leave room for search results when a landscape keyboard is visible.
                int height=MeasureSpec.getSize(h);
                footer.setVisibility(height<u.d(400)?GONE:VISIBLE);
                tabs.setVisibility(height<u.d(310)?GONE:VISIBLE);
                strip.setVisibility(height<u.d(260)?GONE:VISIBLE);
                summary.setVisibility(height<u.d(210)?GONE:VISIBLE);
                super.onMeasure(w,h);
            }
        };
        sheet.setOrientation(LinearLayout.VERTICAL);
        sheet.setClickable(true); sheet.setBackgroundColor(PAPER); u.pad(sheet,14,0);
        root.addView(sheet,new FrameLayout.LayoutParams(u.d(Math.min(404,u.width-24)),-1,Gravity.START));
        LinearLayout header=u.row();
        u.add(header,u.icon(ic_subject,BLUE,0),21,21); u.gap(header,8);
        u.add(header,u.text("学科中心",18,TEXT,true),0,-1);
        u.add(header,u.button(ic_close,"收起学科中心",this::hide),44,44); u.add(sheet,header,-1,54);
        tabs=u.row(); tabs.setBackground(u.shape(SOFT,10,0));
        u.add(sheet,tabs,-1,44); u.gap(sheet,8);
        LinearLayout find=u.row(); find.setPadding(u.d(11),0,u.d(2),0); find.setBackground(u.shape(SOFT,10,0));
        u.add(find,u.icon(ic_search,SUB,0),18,18); u.gap(find,8);
        search=new EditText(u.c); search.setSingleLine(); search.setPadding(0,0,0,0);
        search.setTextSize(14); search.setHint("搜索题号、篇目或讲义"); search.setBackground(null);
        search.setTextColor(TEXT); search.setHintTextColor(FAINT);
        clear=u.button(ic_close,"清除关键词",()->search.setText(""));
        clear.setVisibility(View.GONE); u.pad(clear,12,12);
        search.setImeOptions(EditorInfo.IME_ACTION_SEARCH); search.setOnEditorActionListener((v,i,e)->{keyboard();return true;});
        search.addTextChangedListener(new TextWatcher(){
            public void afterTextChanged(Editable e) {
                clear.setVisibility(e.length()==0?View.GONE:View.VISIBLE);
                if(binding) return;
                state.query=e.toString(); state.position=0;
                if(state.kind.equals("本页")&&!state.query.trim().isEmpty()) {state.kind="全部";buildTabs();}
                refresh();
            }
            public void beforeTextChanged(CharSequence s,int a,int b,int c){}
            public void onTextChanged(CharSequence s,int a,int b,int c){}
        });
        u.add(find,search,0,-1); u.add(find,clear,44,44);
        u.add(sheet,find,-1,44); u.gap(sheet,5);
        strip=new HorizontalScrollView(u.c); strip.setHorizontalScrollBarEnabled(false);
        filters=u.row(); strip.addView(filters); u.add(sheet,strip,-1,44);
        summary=u.text("",12,SUB,false); u.add(sheet,summary,-1,30); u.divider(sheet,false);
        list=new ListView(u.c); list.setDivider(null);
        list.setOnItemClickListener((p,v,i,id)->{state.position=list.getFirstVisiblePosition(); keyboard(); select.accept(items.get(i));});
        u.add(sheet,list,-1,0);
        u.add(sheet,footer,-1,32);
        sheet.setFocusableInTouchMode(true);
    }
    private void keyboard() {
        ((InputMethodManager)u.c.getSystemService(Context.INPUT_METHOD_SERVICE)).hideSoftInputFromWindow(root.getWindowToken(),0);
        search.clearFocus();
    }
    void hide() {state.position=list.getFirstVisiblePosition();keyboard();state.open=false;root.setVisibility(View.GONE);}
    void show(SubjectCatalog catalog,String location,int physical,boolean match) {
        data=catalog; path=location; page=physical;
        String context=path+"#"+page;
        if(match && !path.isEmpty() && (!context.equals(state.context) ||
                (!data.subject(path).isEmpty()&&!data.subject(path).equals(state.subject)))) {
            String subject=data.subject(path);
            if(!subject.isEmpty()) {
                state.subject=subject;
                state.kind=data.filter(subject,"本页","",path,page).isEmpty()?"讲义":"本页";
                state.query=""; state.position=0;
            } else { state.kind="全部"; state.query=""; state.position=0; }
        }
        if(path.isEmpty()&&state.kind.equals("本页")) {state.kind="全部";state.position=0;}
        state.context=context; state.open=true; root.setVisibility(View.VISIBLE);
        binding=true;search.setText(state.query);search.setSelection(state.query.length());binding=false;
        buildTabs(); refresh();
    }
    void read(String title,String text) { read(title,text,""); }
    void read(String title,String text,String answer) {
        ScrollView scroll=new ScrollView(u.c);
        TextView body=u.text(text.trim().isEmpty()?"暂无正文":text,16,TEXT,false);
        body.setMaxLines(Integer.MAX_VALUE); body.setEllipsize(null); body.setLineSpacing(u.d(4),1.1f);
        body.setTextIsSelectable(true); u.pad(body,18,12); scroll.addView(body);
        boolean math=(text+answer).contains("\\(")||(text+answer).contains("\\[")||(text+answer).contains("$");
        MathCard renderer=null;
        if(math) {
            try { renderer=new MathCard(u.c); renderer.show(text); }
            catch(RuntimeException ignored) {renderer=null;}
        }
        MathCard card=renderer;
        FrameLayout content=new FrameLayout(u.c) {
            @Override protected void onMeasure(int w,int h) {
                int room=getResources().getConfiguration().screenHeightDp;
                int max=u.d(Math.max(96,Math.min(510,room-190)));
                if(MeasureSpec.getMode(h)!=MeasureSpec.UNSPECIFIED) max=Math.min(max,MeasureSpec.getSize(h));
                super.onMeasure(w,MeasureSpec.makeMeasureSpec(max,MeasureSpec.AT_MOST));
            }
        };
        if(card!=null) card.view().setMinimumHeight(u.d(96));
        content.addView(card==null?scroll:card.view(),new FrameLayout.LayoutParams(-1,-2));
        TextView heading=u.text(title,17,TEXT,true);
        heading.setMaxLines(2); heading.setPadding(u.d(18),u.d(18),u.d(18),u.d(6));
        AlertDialog.Builder builder=new AlertDialog.Builder(u.c).setCustomTitle(heading)
                .setView(content).setPositiveButton("返回",null);
        if(!answer.isEmpty())builder.setNeutralButton("查看答案与解析",null);
        AlertDialog dialog=builder.create();
        if(card!=null) dialog.setOnDismissListener(v->card.close());
        dialog.setOnShowListener(event->{
            if(answer.isEmpty())return;
            Button reveal=dialog.getButton(AlertDialog.BUTTON_NEUTRAL);
            reveal.setOnClickListener(v->{
                boolean showing=reveal.isSelected();
                reveal.setSelected(!showing);
                if(card!=null) card.show(showing?text:answer); else body.setText(showing?text:answer);
                reveal.setText(showing?"查看答案与解析":"返回题面");
                scroll.scrollTo(0,0);
            });
        });
        u.showDialog(dialog,card==null?528:584);
    }
    private void buildTabs() {
        tabs.removeAllViews(); filters.removeAllViews();
        for(String subject:SubjectCatalog.SUBJECTS){
            boolean selected=state.subject.equals(subject);
            TextView b=u.text(subject,14,selected?PAPER:SUB,true); b.setGravity(Gravity.CENTER);
            u.tap(b,selected?BLUE:0,8,()->{
                keyboard();state.subject=subject;state.kind="全部";state.position=0;
                binding=true;search.setText("");state.query="";binding=false; buildTabs();refresh();
            });
            u.surface(b,selected?BLUE:0,8,3); b.setSelected(selected); u.add(tabs,b,0,44);
        }
        Set<String> kinds=new LinkedHashSet<>();
        kinds.add("全部");
        if(!path.isEmpty() && !data.filter(state.subject,"本页","",path,page).isEmpty()) kinds.add("本页");
        for(SubjectCatalog.Item e:data.groups.get(state.subject)) kinds.add(e.kind);
        if(!kinds.contains(state.kind)) state.kind="全部";
        for(String kind:kinds) {
            boolean selected=state.kind.equals(kind);
            TextView b=u.text(kind,13,selected?BLUE:SUB,selected); b.setGravity(Gravity.CENTER);
            u.tap(b,selected?TINT:0,9,()->{
                state.kind=kind;state.position=0;keyboard();
                if(kind.equals("本页")) {binding=true;search.setText("");state.query="";binding=false;}
                buildTabs();refresh();
            });
            u.surface(b,selected?TINT:0,8,4); u.pad(b,12,0); b.setSelected(selected);
            u.add(filters,b,-2,44);
            if(selected) strip.post(()->{
                if(b.getParent()==filters) strip.scrollTo(Math.max(0,b.getLeft()-(strip.getWidth()-b.getWidth())/2),0);
            });
        }
    }
    private void refresh() {
        items=data.filter(state.subject,state.kind,state.query,path,page);
        int available=0;
        for(SubjectCatalog.Item e:items) if(e.page==0||data.resolve(e.path)!=null) available++;
        summary.setText(items.isEmpty()?(state.query.isEmpty()?"暂无资料，请检查仓库同步或重新扫描":"没有匹配结果，试试其他题号"):
                (state.kind.equals("本页")?"PDF "+page+" 页   ·   ":"")+items.size()+" 项   ·   "+available+" 项在本机"
                        +(data.errors.isEmpty()?"":"   ·   部分索引读取失败"));
        list.setAdapter(new Rows()); list.setSelection(Math.min(Math.max(0,state.position),Math.max(0,items.size()-1)));
    }
    private final class Rows extends BaseAdapter {
        public int getCount(){return items.size();}
        public Object getItem(int i){return items.get(i);}
        public long getItemId(int i){return i;}
        public View getView(int i,View recycled,ViewGroup parent){
            SubjectCatalog.Item e=items.get(i);
            LinearLayout line=(LinearLayout)recycled;
            if(line==null){
                line=u.row();u.pad(line,0,5);
                TextView kind=u.text("",12,BLUE,true);kind.setGravity(Gravity.CENTER);
                u.add(line,kind,56,32);u.gap(line,10);
                LinearLayout labels=u.col();
                u.add(labels,u.text("",14,TEXT,true),-1,24);u.add(labels,u.text("",12,SUB,false),-1,21);
                u.add(line,labels,0,45);u.add(line,u.icon(ic_right,FAINT,0),16,16);
            }
            boolean offline=e.page>0 && data.resolve(e.path)==null;
            TextView kind=(TextView)line.getChildAt(0);
            kind.setText(offline?"待同步":e.kind);kind.setTextColor(offline?SUB:BLUE);
            kind.setBackground(u.shape(offline?SOFT:TINT,7,0));
            LinearLayout labels=(LinearLayout)line.getChildAt(2);
            ((TextView)labels.getChildAt(0)).setText(e.title);
            ((TextView)labels.getChildAt(1)).setText(e.detail);
            return line;
        }
    }
}
