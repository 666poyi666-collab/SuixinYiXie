package local.poyi.handnote;

import java.io.*;
import java.util.Arrays;
import java.util.Objects;

/** Cheap change detection for an open document. Never used to authorize a save. */
final class InkSource {
    private final String address;
    private final long size, modified;
    private final byte[] header;

    InkSource(String address,long size,long modified,InputStream input)throws IOException{
        this.address=address;this.size=size;this.modified=modified;
        // Desktop and tablet both put reviewRevision before the pages. Reading
        // the prefix catches changes even when SAF rounds timestamps to seconds.
        if(input==null){header=null;return;}
        try(InputStream stream=input){
            byte[] first=new byte[512];
            int used=0;
            while(used<first.length){
                int n=stream.read(first,used,first.length-used);
                if(n<0)break;
                if(n==0)throw new IOException("笔迹正在传输");
                used+=n;
            }
            if(used==0||size>0&&used!=Math.min(size,first.length))throw new IOException("笔迹正在传输");
            header=Arrays.copyOf(first,used);
        }
    }

    long bytes(){return address==null?0:size>0?size:-1;}

    boolean same(InkSource other){
        return other!=null&&Objects.equals(address,other.address)&&size==other.size
                &&modified==other.modified&&Arrays.equals(header,other.header);
    }
}
