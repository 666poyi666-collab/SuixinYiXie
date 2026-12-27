package local.poyi.handnote;

import java.util.regex.*;

/** Plain text view of known note fields. Never executes markup or follows embedded links. */
final class StudyNote {
    final String title,summary,prompt,answer;
    private static final Pattern END=Pattern.compile("(?m)^---[ \\t]*$");
    private static final Pattern QUESTION=Pattern.compile("(?m)^##\\s*题面[ \\t]*$");
    private static final Pattern NEXT=Pattern.compile("(?m)^##[ \\t]+");
    private static String field(String header,String name) {
        Matcher m=Pattern.compile("(?m)^"+name+":[ \\t]*([^\\n]*)$").matcher(header);
        return m.find()?m.group(1).trim().replaceAll("^\"|\"$",""):"";
    }
    StudyNote(String raw,String fallback,boolean mistake) {
        String source=raw.replace("\r","").trim(), meta="";
        if(source.startsWith("---\n")) {
            Matcher end=END.matcher(source);
            if(end.find(4)) {
                meta=source.substring(4,end.start());
                source=source.substring(end.end()).trim();
            }
        }
        String name=field(meta,"label");
        title=name.isEmpty()?fallback:name;
        summary=(field(meta,"section")+"  "+field(meta,"topic")).trim();
        Matcher m=QUESTION.matcher(source);
        if(mistake && m.find()) {
            String rest=source.substring(m.end()).trim();
            Matcher next=NEXT.matcher(rest);
            if(next.find()) {
                prompt=rest.substring(0,next.start()).trim();
                answer=rest.substring(next.start()).replaceAll("(?m)^##[ \\t]+","").trim();
                return;
            }
            source=rest;
        }
        prompt=source;answer="";
    }
}
