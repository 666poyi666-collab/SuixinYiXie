package local.poyi.handnote;

import android.content.Context;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import android.util.AtomicFile;
import java.io.*;
import java.security.*;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import javax.crypto.*;
import javax.crypto.spec.GCMParameterSpec;

/** User-supplied, device-local read access. No credential is distributed with the APK. */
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
    private SecretKey key(boolean create)throws Exception{
        KeyStore ks=store();
        if(ks.containsAlias(ALIAS))return (SecretKey)ks.getKey(ALIAS,null);
        if(!create)throw new GeneralSecurityException();
        KeyGenerator generator=KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES,"AndroidKeyStore");
        generator.init(new KeyGenParameterSpec.Builder(ALIAS,KeyProperties.PURPOSE_ENCRYPT|KeyProperties.PURPOSE_DECRYPT)
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).build());
        return generator.generateKey();
    }
    void save(String token)throws Exception{
        Cipher cipher=Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.ENCRYPT_MODE,key(true));
        byte[] iv=cipher.getIV();
        if(iv.length!=12)throw new GeneralSecurityException();
        byte[] data=cipher.doFinal(token.getBytes(StandardCharsets.UTF_8));
        FileOutputStream file=value.startWrite();
        try{
            file.write(iv);file.write(data);
            value.finishWrite(file);
        }catch(IOException e){value.failWrite(file);throw e;}
    }
    String read()throws Exception{
        byte[] data=value.readFully();
        if(data.length<29||data.length>2048)throw new GeneralSecurityException();
        Cipher cipher=Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.DECRYPT_MODE,key(false),new GCMParameterSpec(128,data,0,12));
        byte[] bytes=cipher.doFinal(data,12,data.length-12);
        try{return new String(bytes,StandardCharsets.UTF_8);}finally{Arrays.fill(bytes,(byte)0);}
    }
}
