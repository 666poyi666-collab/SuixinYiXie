package local.poyi.handnote;

import android.content.Context;
import android.util.AtomicFile;
import java.io.File;
import java.security.KeyStore;

/** Removal only. Public updates never read, decrypt or send a legacy credential. */
final class ReleaseAccess {
    private final AtomicFile value;
    private static final String ALIAS="sxxy.release.access";
    ReleaseAccess(Context c){
        value=new AtomicFile(new File(c.getNoBackupFilesDir(),"release-access"));
    }
    boolean connected(){return value.getBaseFile().isFile();}
    private KeyStore store()throws Exception{
        KeyStore ks=KeyStore.getInstance("AndroidKeyStore");
        ks.load(null);return ks;
    }
    void forget()throws Exception{
        value.delete();
        KeyStore ks=store();
        if(ks.containsAlias(ALIAS))ks.deleteEntry(ALIAS);
    }
}
