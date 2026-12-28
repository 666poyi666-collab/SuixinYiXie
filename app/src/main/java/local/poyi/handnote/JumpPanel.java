package local.poyi.handnote;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.net.Uri;
import android.text.InputType;
import android.view.*;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.*;
import java.util.*;
import java.util.function.Consumer;

import static local.poyi.handnote.R.drawable.*;
import static local.poyi.handnote.Ui.*;

/** One child of the PDF surface. Uncovered touches still reach the native ink view. */
final class JumpPanel {
    private final Ui u;
    private final SubjectWeb plugins;
    private final Uri tree;
    private final VaultIndex vault;
    private final ReaderSession session;
    private final Consumer<SubjectCatalog.Item> navigate;
    private final LinearLayout panel,bar;
    private final FrameLayout body;
    private final TextView subjectButton;
    private final ImageView foldButton;
    private FrameLayout stage;
    private String subject;
    private boolean folded,closed;
    private float rx=1f,ry=.13f;
    private final View.OnLayoutChangeListener resize=(v,l,t,r,b,ol,ot,or,ob)->fit();
    private final Runnable publish=this::refreshPage;
    private TextView pageLabel;
    private EditText pageField;

    static boolean indexed(String name){
        return "数学".equals(name)||"化学".equals(name)||"生物".equals(name);
    }

    JumpPanel(Ui ui,FrameLayout parent,SubjectWeb plugins,Uri tree,VaultIndex vault,
              ReaderSession session,Consumer<SubjectCatalog.Item> navigate,Runnable dismiss,String name){
        this.u=ui;this.plugins=plugins;this.tree=tree;this.vault=vault;
        this.session=session;this.navigate=navigate;
        panel=u.col();panel.setClickable(true);
        panel.setBackground(u.shape(PAPER,16,LINE));panel.setClipToOutline(true);
        panel.setElevation(u.d(9));
        bar=u.row();bar.setBackgroundColor(PAPER);u.pad(bar,3,0);
        View grip=new View(u.c){
            final Paint paint=new Paint(Paint.ANTI_ALIAS_FLAG);
            protected void onDraw(Canvas c){
                paint.setColor(SUB);
                for(int i=-1;i<=1;i++)for(int j:new int[]{-1,1})
                    c.drawCircle(getWidth()/2f+j*u.d(3),getHeight()/2f+i*u.d(6),1.4f*u.density,paint);
            }
        };
        grip.setContentDescription("拖动题卡");u.add(bar,grip,32,-1);
        subjectButton=u.center("",14,TEXT,true);
        u.tap(subjectButton,0,9,()->{if(folded)fold(false);else choose();});
        u.add(bar,subjectButton,-2,38);
        u.add(bar,new Space(u.c),0,1);
        foldButton=u.button(ic_down,"收起题卡",()->fold(true));u.add(bar,foldButton,40,40);
        u.add(bar,u.button(ic_close,"关闭题卡",dismiss),40,40);
        u.add(panel,bar,-1,42);
        body=new FrameLayout(u.c);u.add(panel,body,-1,0);
        bindDrag(bar);bindDrag(grip);
        attach(parent);select(name);
    }

    void attach(FrameLayout parent){
        if(stage!=null)stage.removeOnLayoutChangeListener(resize);
        if(panel.getParent() instanceof ViewGroup)((ViewGroup)panel.getParent()).removeView(panel);
        stage=parent;
        stage.addView(panel,new FrameLayout.LayoutParams(1,1,Gravity.TOP|Gravity.LEFT));
        stage.addOnLayoutChangeListener(resize);
        fit();
    }
    private void fit(){
        if(closed||stage.getWidth()<1||stage.getHeight()<1)return;
        int margin=u.d(6);
        int w=Math.min(u.d(folded?162:358),Math.max(1,stage.getWidth()-margin*2));
        int h=Math.min(u.d(folded?42:"本书".equals(subject)?148:578),Math.max(1,stage.getHeight()-margin*2));
        FrameLayout.LayoutParams p=(FrameLayout.LayoutParams)panel.getLayoutParams();
        if(p.width!=w||p.height!=h){p.width=w;p.height=h;panel.setLayoutParams(p);}
        panel.setTranslationX(margin+rx*Math.max(0,stage.getWidth()-w-2*margin));
        panel.setTranslationY(margin+ry*Math.max(0,stage.getHeight()-h-2*margin));
    }
    @android.annotation.SuppressLint("ClickableViewAccessibility")
    private void bindDrag(View handle){
        handle.setOnTouchListener(new View.OnTouchListener(){
            float x,y,startX,startY;
            boolean moved;
            final int slop=ViewConfiguration.get(u.c).getScaledTouchSlop();
            @Override public boolean onTouch(View v,MotionEvent e){
                switch(e.getActionMasked()){
                    case MotionEvent.ACTION_DOWN:
                        x=e.getRawX();y=e.getRawY();moved=false;
                        startX=panel.getTranslationX();startY=panel.getTranslationY();return true;
                    case MotionEvent.ACTION_MOVE:
                        float dx=e.getRawX()-x,dy=e.getRawY()-y;
                        if(!moved&&Math.abs(dx)+Math.abs(dy)<slop)return true;
                        moved=true;
                        int edge=u.d(6),ax=stage.getWidth()-panel.getWidth()-2*edge,ay=stage.getHeight()-panel.getHeight()-2*edge;
                        if(ax>0)rx=Math.max(0f,Math.min(1f,(startX+dx-edge)/ax));
                        if(ay>0)ry=Math.max(0f,Math.min(1f,(startY+dy-edge)/ay));
                        fit();return true;
                    case MotionEvent.ACTION_UP:if(!moved&&folded)fold(false);return true;
                    default:return true;
                }
            }
        });
    }
    private void choose(){
        Ui.Menu menu=u.new Menu();
        for(String name:new String[]{"数学","化学","生物","英语","本书"})
            menu.item(0,name.equals("本书")?"本书翻页":name+"题卡",name.equals(subject),()->select(name));
        menu.show(subjectButton,168);
    }
    private void select(String name){
        if(!indexed(name)&&!"英语".equals(name))name="本书";
        if(name.equals(subject))return;
        plugins.closeJump();body.removeAllViews();pageLabel=null;pageField=null;
        subject=name;
        fold(false);
        if(indexed(name))plugins.attachJump(body,tree,vault,name,session,this::open);
        else pages();
        refreshPage();
    }

    private void hideKeyboard(){
        if(!panel.hasFocus())return;
        panel.clearFocus();
        InputMethodManager input=(InputMethodManager)u.c.getSystemService(Context.INPUT_METHOD_SERVICE);
        if(input!=null)input.hideSoftInputFromWindow(panel.getWindowToken(),0);
    }
    boolean folded(){return folded;}
    void fold(boolean small){
        if(closed)return;
        if(small)hideKeyboard();
        if(folded!=small&&stage.getHeight()>0){
            int nextHeight=u.d(small?42:"本书".equals(subject)?148:578);
            int available=stage.getHeight()-nextHeight-u.d(12);
            if(available>0)ry=Math.min(1,Math.max(0,(panel.getTranslationY()-u.d(6))/available));
        }
        folded=small;
        subjectButton.setText(small?subject+" ↗":subject+"  ▾");
        u.label(subjectButton,small?"展开"+subject+"题卡":"切换题卡科目");
        u.pad(subjectButton,8,0);
        body.setVisibility(small?View.GONE:View.VISIBLE);
        foldButton.setVisibility(small?View.GONE:View.VISIBLE);
        panel.setBackground(u.shape(PAPER,small?21:16,LINE));
        fit();
        if(!small)pageChanged();
    }
    private void open(SubjectCatalog.Item item){
        if(closed||folded||!session.active()||session.writing()||session.loading())return;
        hideKeyboard();
        navigate.accept(item);
    }
    void pageChanged(){
        panel.removeCallbacks(publish);
        if(!closed&&!folded)panel.postDelayed(publish,64);
    }
    private void refreshPage(){
        if(closed||folded||!session.active())return;
        if(indexed(subject)){
            plugins.jumpPage(session.path(),session.physicalPage(),session.pageCount());
        }else if(pageLabel!=null){
            pageLabel.setText(session.path().substring(session.path().lastIndexOf('/')+1));
            if(!pageField.hasFocus())pageField.setText(String.valueOf(session.physicalPage()));
            pageField.setHint("1–"+session.pageCount());
        }
    }

    // English has an indexed reading pack. For other unindexed PDFs offer only
    // known physical pages; never assume a printed question number is a page.
    private void pages(){
        LinearLayout col=u.col();u.pad(col,12,6);body.addView(col,new FrameLayout.LayoutParams(-1,-1));
        pageLabel=u.text("",14,TEXT,true);u.add(col,pageLabel,-1,36);
        LinearLayout controls=u.row();
        u.add(controls,u.button(ic_left,"上一页",()->go(session.physicalPage()-1)),40,42);
        pageField=new EditText(u.c);
        pageField.setTextColor(TEXT);pageField.setGravity(Gravity.CENTER);pageField.setSelectAllOnFocus(true);
        pageField.setInputType(InputType.TYPE_CLASS_NUMBER);pageField.setImeOptions(EditorInfo.IME_ACTION_GO);
        pageField.setContentDescription("PDF 页码");
        pageField.setOnEditorActionListener((field,id,event)->{
            try{go(Integer.parseInt(field.getText().toString()));}catch(NumberFormatException ignored){}
            return true;
        });
        u.add(controls,pageField,0,46);
        u.add(controls,u.button(ic_right,"下一页",()->go(session.physicalPage()+1)),40,42);
        u.add(col,controls,-1,46);
        if(!subject.equals("英语"))return;
        ArrayList<SubjectCatalog.Item> hits=new ArrayList<>();
        for(SubjectCatalog.Item item:vault.subjects.groups.get(subject))
            if(item.page>0&&"paper".equals(item.data.type)&&SubjectWebPolicy.book(subject,item.path)
                    &&vault.subjects.resolve(item.path)!=null)hits.add(item);
        ListView list=new ListView(u.c);
        list.setAdapter(new BaseAdapter(){
            public int getCount(){return hits.size();}
            public Object getItem(int i){return hits.get(i);}
            public long getItemId(int i){return i;}
            public View getView(int i,View old,ViewGroup parent){
                TextView line=old instanceof TextView?(TextView)old:u.text("",14,TEXT,false);
                SubjectCatalog.Item item=hits.get(i);line.setMaxLines(2);u.pad(line,8,9);
                line.setText(item.title+"\n"+item.detail);return line;
            }
        });
        list.setOnItemClickListener((parent,v,i,id)->open(hits.get(i)));
        if(hits.isEmpty())u.add(col,u.text("暂无已同步的阅读题组",13,SUB,false),-1,40);
        else u.add(col,list,-1,0);
    }
    private void go(int page){
        if(session.loading()||session.writing()||page<1||page>session.pageCount()){
            pageField.setError("请输入 1 到 "+session.pageCount()+" 之间的页码");return;
        }
        hideKeyboard();session.jump(page-1);pageChanged();
    }
    void close(){
        closed=true;panel.removeCallbacks(publish);hideKeyboard();
        stage.removeOnLayoutChangeListener(resize);
        stage.removeView(panel);plugins.closeJump();
    }
}
