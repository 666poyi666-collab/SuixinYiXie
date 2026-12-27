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
        root=new FrameLayout(u.c); root.setBackgroundColor(0x470d1635); root.setOnClickListener(v->hide());
        root.setVisibility(View.GONE);
        LinearLayout sheet=u.col(); sheet.setClickable(true); sheet.setBackgroundColor(PAPER); u.pad(sheet,20,0);
        root.addView(sheet,new FrameLayout.LayoutParams(u.d(Math.min(482,u.width-40)),-1,Gravity.START));
        LinearLayout header=u.row();
        u.add(header,u.text("学科中心",23,TEXT,true),0,-1);
        u.add(header,u.button(ic_close,"收起学科中心",this::hide),44,44); u.add(sheet,header,-1,72);
        tabs=u.row(); u.add(sheet,tabs,-1,44); u.gap(sheet,18);
        LinearLayout find=u.row(); u.pad(find,10,0); find.setBackground(u.shape(SOFT,12,0));
        u.add(find,u.icon(ic_search,SUB,0),20,20); u.gap(find,10);
        search=new EditText(u.c); search.setSingleLine(); search.setPadding(0,0,0,0);
        search.setTextSize(15); search.setHint("搜索题号、篇目或讲义"); search.setBackground(null);
        search.setImeOptions(EditorInfo.IME_ACTION_SEARCH); search.setOnEditorActionListener((v,i,e)->{keyboard();return true;});
        search.addTextChangedListener(new TextWatcher(){
            public void afterTextChanged(Editable e) {
                if(binding) return;
                state.query=e.toString(); state.position=0;
                if(state.kind.equals("本页")&&!state.query.trim().isEmpty()) {state.kind="全部";buildTabs();}
                refresh();
            }
            public void beforeTextChanged(CharSequence s,int a,int b,int c){}
            public void onTextChanged(CharSequence s,int a,int b,int c){}
        });
        u.add(find,search,0,-1); u.add(find,u.button(ic_close,"清除关键词",()->search.setText("")),40,40);
        u.add(sheet,find,-1,46); u.gap(sheet,12);
        HorizontalScrollView strip=new HorizontalScrollView(u.c); strip.setHorizontalScrollBarEnabled(false);
        filters=u.row(); strip.addView(filters); u.add(sheet,strip,-1,42);
        summary=u.text("",13,SUB,false); u.add(sheet,summary,-1,36); u.divider(sheet,false);
        list=new ListView(u.c); list.setDivider(null);
        list.setOnItemClickListener((p,v,i,id)->{state.position=list.getFirstVisiblePosition(); keyboard(); select.accept(items.get(i));});
        u.add(sheet,list,-1,0);
        TextView footer=u.text("仅浏览学科资料，打开题目不会修改学习进度",12,SUB,false);
        u.add(sheet,footer,-1,40);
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
        TextView body=u.text(text.trim().isEmpty()?"暂无正文":text,17,TEXT,false);
        body.setMaxLines(Integer.MAX_VALUE); body.setEllipsize(null); body.setLineSpacing(u.d(5),1.14f);
        body.setTextIsSelectable(true); u.pad(body,24,16); scroll.addView(body);
        boolean math=(text+answer).contains("\\(")||(text+answer).contains("\\[")||(text+answer).contains("$");
        MathCard renderer=null;
        if(math) {
            try { renderer=new MathCard(u.c); renderer.show(text); }
            catch(RuntimeException ignored) {renderer=null;}
        }
        MathCard card=renderer;
        View content=scroll;
        if(card!=null) {
            FrameLayout area=new FrameLayout(u.c);
            int room=u.c.getResources().getConfiguration().screenHeightDp;
            area.addView(card.view(),new FrameLayout.LayoutParams(-1,u.d(Math.max(120,Math.min(600,room-230)))));
            content=area;
        }
        AlertDialog.Builder builder=new AlertDialog.Builder(u.c).setTitle(title).setView(content).setPositiveButton("返回",null);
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
        dialog.show();
    }
    private void buildTabs() {
        tabs.removeAllViews(); filters.removeAllViews();
        for(String subject:SubjectCatalog.SUBJECTS){
            boolean selected=state.subject.equals(subject);
            TextView b=u.text(subject,16,selected?PAPER:TEXT,true); b.setGravity(Gravity.CENTER);
            u.tap(b,selected?BLUE:0,11,()->{
                keyboard();state.subject=subject;state.kind="全部";state.position=0;
                binding=true;search.setText("");state.query="";binding=false; buildTabs();refresh();
            });
            u.add(tabs,b,0,42);
        }
        Set<String> kinds=new LinkedHashSet<>();
        kinds.add("全部");
        if(!path.isEmpty() && !data.filter(state.subject,"本页","",path,page).isEmpty()) kinds.add("本页");
        for(SubjectCatalog.Item e:data.groups.get(state.subject)) kinds.add(e.kind);
        if(!kinds.contains(state.kind)) state.kind="全部";
        for(String kind:kinds) {
            boolean selected=state.kind.equals(kind);
            TextView b=u.text(kind,14,selected?BLUE:SUB,true); b.setGravity(Gravity.CENTER); u.pad(b,14,0);
            u.tap(b,selected?TINT:SOFT,10,()->{
                state.kind=kind;state.position=0;keyboard();
                if(kind.equals("本页")) {binding=true;search.setText("");state.query="";binding=false;}
                buildTabs();refresh();
            });
            u.add(filters,b,-2,36); u.gap(filters,7);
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
                line=u.row();u.pad(line,0,8);
                TextView kind=u.text("",12,BLUE,true);kind.setGravity(Gravity.CENTER);
                u.add(line,kind,58,37);u.gap(line,12);
                LinearLayout labels=u.col();
                u.add(labels,u.text("",15,TEXT,true),-1,27);u.add(labels,u.text("",12,SUB,false),-1,23);
                u.add(line,labels,0,52);u.add(line,u.icon(ic_right,FAINT,0),17,17);
            }
            boolean offline=e.page>0 && data.resolve(e.path)==null;
            TextView kind=(TextView)line.getChildAt(0);
            kind.setText(offline?"待同步":e.kind);kind.setTextColor(offline?SUB:BLUE);
            kind.setBackground(u.shape(offline?SOFT:TINT,9,0));
            LinearLayout labels=(LinearLayout)line.getChildAt(2);
            ((TextView)labels.getChildAt(0)).setText(e.title);
            ((TextView)labels.getChildAt(1)).setText(e.detail);
            return line;
        }
    }
}
