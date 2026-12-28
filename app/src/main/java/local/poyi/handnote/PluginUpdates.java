package local.poyi.handnote;

import android.content.*;
import android.net.Uri;
import android.util.AtomicFile;
import java.io.*;
import java.util.*;

/** Load on the scanner queue. Source JS in the vault is never executable. */
final class PluginUpdates {
    private final File directory;
    private final VaultFiles files;
    private final Map<String,String> checked=new HashMap<>();
    private String stamp(Uri uri){
        String[] cols={android.provider.DocumentsContract.Document.COLUMN_LAST_MODIFIED,
                android.provider.DocumentsContract.Document.COLUMN_SIZE};
        try(android.database.Cursor c=files.resolver.query(uri,cols,null,null,null)){
            if(c!=null&&c.moveToFirst()&&c.getLong(0)>0&&c.getLong(1)>0)
                return uri+"/"+c.getLong(0)+"/"+c.getLong(1);
        }catch(RuntimeException ignored){}
        return null;
    }
    private volatile Map<String,PluginBundle> installed=Collections.emptyMap();
    volatile String status="正在检查插件";
    PluginUpdates(Context context,Uri tree){
        directory=new File(context.getNoBackupFilesDir(),"html-plugins/"+StudyJson.hash(tree.toString()));
        files=new VaultFiles(context.getContentResolver(),tree);
    }
    PluginBundle get(String subject){return installed.get(SubjectWebPolicy.code(subject));}
    private byte[] read(InputStream stream)throws IOException{
        if(stream==null)throw new IOException();
        try(InputStream input=stream;ByteArrayOutputStream data=new ByteArrayOutputStream()){
            byte[] buf=new byte[32768];
            for(int n;(n=input.read(buf))!=-1;){
                if(data.size()+n>PluginBundle.LIMIT)throw new IOException();
                data.write(buf,0,n);
            }
            return data.toByteArray();
        }
    }
    synchronized boolean refresh(){
        int failures=0;
        Uri root=null;
        try{root=files.folder("随心一写","插件包");}catch(Exception e){failures++;}
        Map<String,PluginBundle> next=new HashMap<>(installed);
        boolean changed=false;
        for(String name:SubjectCatalog.SUBJECTS){
            String code=SubjectWebPolicy.code(name);
            if(code==null)continue;
            AtomicFile file=new AtomicFile(new File(directory,code+".sxplug"));
            PluginBundle local=installed.get(code);
            if(local==null)try{
                PluginBundle cached=PluginBundle.parse(read(file.openRead()),code);
                if(cached.revision>PluginBundle.BUILTIN){next.put(code,cached);local=cached;changed=true;}
            }catch(FileNotFoundException missing){}catch(Exception invalid){failures++;}
            if(root==null)continue;
            try{
                Uri address=files.child(root,code+".sxplug",false);
                if(address==null){checked.remove(code);continue;}
                String stamp=stamp(address);
                if(local!=null&&stamp!=null&&stamp.equals(checked.get(code)))continue;
                byte[] bytes=read(files.resolver.openInputStream(address));
                PluginBundle bundle=PluginBundle.parse(bytes,code);
                if(bundle.revision<=(local==null?PluginBundle.BUILTIN:local.revision))continue;
                if(!directory.isDirectory()&&!directory.mkdirs())throw new IOException();
                FileOutputStream out=file.startWrite();
                try{out.write(bytes);file.finishWrite(out);}
                catch(IOException failure){file.failWrite(out);throw failure;}
                if(stamp!=null)checked.put(code,stamp);
                next.put(code,bundle);changed=true;
            }catch(Exception incomplete){failures++;}
        }
        installed=Collections.unmodifiableMap(next);
        status=failures==0?(next.isEmpty()?"正在使用内置版本":"已更新 "+next.size()+" 个插件"):"插件包未通过校验，保留可用版本";
        return changed;
    }
}
