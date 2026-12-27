package local.poyi.handnote;

import android.graphics.Typeface;
import android.text.*;
import android.text.style.*;
import java.util.regex.*;

/** Lightweight local typography for plain lesson notes, never executes embedded content. */
final class LessonText {
    private static final Pattern MARK=Pattern.compile("(?m)^(#{1,4})[ \\t]+([^\\n]+)|\\*\\*([^*\\n]{1,500})\\*\\*|\\$([^$\\n]{1,320})\\$");
    static CharSequence format(String text,int color){
        if(text==null||text.isEmpty())return "";
        if(text.length()>65000)return text;
        Matcher tokens=MARK.matcher(text);
        SpannableStringBuilder b=new SpannableStringBuilder();int previous=0;
        while(tokens.find()) {
            b.append(text,previous,tokens.start());int start=b.length();
            if(tokens.group(4)!=null){
                String math=tokens.group(4);
                b.append(math);
                b.setSpan(new TypefaceSpan("serif"),start,b.length(),Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                b.setSpan(new ForegroundColorSpan(color),start,b.length(),Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            }else{
                b.append(tokens.group(2)==null?tokens.group(3):tokens.group(2));
                b.setSpan(new StyleSpan(Typeface.BOLD),start,b.length(),Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                if(tokens.group(2)!=null)b.setSpan(new RelativeSizeSpan(.92f),start,b.length(),Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            }
            previous=tokens.end();
        }
        b.append(text,previous,text.length());return b;
    }
}
