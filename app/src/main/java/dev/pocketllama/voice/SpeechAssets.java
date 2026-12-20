package dev.pocketllama.voice;
import android.content.Context;
import org.json.*;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;

/** All model bytes are in the APK. No model or audio downloads at runtime. */
public final class SpeechAssets {
    private SpeechAssets(){}
    public static File prepare(Context c)throws Exception{
        return prepare(c,true);
    }
    public static File prepare(Context c,boolean includeCam)throws Exception{
        File dir=new File(c.getFilesDir(),"speech-models-v1");if(!dir.isDirectory()&&!dir.mkdirs())throw new IOException("Нет места для речевых моделей");
        JSONObject manifest;try(InputStream in=c.getAssets().open("speech/manifest.json")){manifest=new JSONObject(read(in));}
        JSONArray files=manifest.getJSONArray("files");
        // The caller owns ModelLease, so first-use extraction cannot race another speech job.
        for(int i=0;i<files.length();i++){JSONObject entry=files.getJSONObject(i);String name=entry.getString("name");if(!name.matches("[a-zA-Z0-9._-]+"))throw new IOException("Некорректный пакет моделей");
            if(!includeCam&&name.equals("campplus.onnx"))continue;
            File target=new File(dir,name);File marker=new File(dir,name+".ok");
            if(target.length()==entry.getLong("bytes")&&marker.length()==64&&marker.isFile()){
                try(InputStream in=new FileInputStream(marker)){if(read(in).equals(entry.getString("sha256")))continue;}
            }
            if(dir.getUsableSpace()<entry.getLong("bytes")+64*1024*1024L)throw new IOException("Недостаточно места для речевых моделей (нужно около 310 МБ)");
            File part=new File(dir,name+".part");MessageDigest md=MessageDigest.getInstance("SHA-256");long count=0;
            try(InputStream in=c.getAssets().open("speech/"+name);FileOutputStream out=new FileOutputStream(part)){byte[] b=new byte[128*1024];int n;while((n=in.read(b))!=-1){out.write(b,0,n);md.update(b,0,n);count+=n;}out.getFD().sync();}
            StringBuilder hash=new StringBuilder();for(byte b:md.digest())hash.append(String.format(java.util.Locale.ROOT,"%02x",b&255));
            if(count!=entry.getLong("bytes")||!hash.toString().equals(entry.getString("sha256"))){part.delete();throw new IOException("Проверка модели не прошла: "+name);}
            if(!part.renameTo(target))throw new IOException("Не удалось сохранить "+name);
            try(FileOutputStream out=new FileOutputStream(marker)){out.write(hash.toString().getBytes(StandardCharsets.US_ASCII));out.getFD().sync();}
        }
        // Only remove obsolete, app-extracted model files after a verified v4 install.
        // The encrypted database, audio and completed transcriptions live elsewhere.
        discardCachedModel(dir,"gigaam.int8.onnx");
        discardCachedModel(dir,"tokens.tsv");
        File oldEnglish = new File(c.getFilesDir(), "moonshine-medium-en-v1");
        if (oldEnglish.isDirectory()) {
            for (String name : new String[]{"adapter.ort", "cross_kv.ort", "decoder_kv.ort",
                    "decoder_kv_with_attention.ort", "encoder.ort", "frontend.model.ort",
                    "frontend.weights.ort", "streaming_config.json", "tokenizer.bin"}) {
                discardCachedModel(oldEnglish, name);
            }
        }
        return dir;
    }
    private static void discardCachedModel(File dir, String name) {
        for (String suffix : new String[]{"", ".ok", ".part"}) new File(dir, name + suffix).delete();
    }
    private static String read(InputStream in)throws IOException{ByteArrayOutputStream out=new ByteArrayOutputStream();byte[] b=new byte[4096];int n;while((n=in.read(b))!=-1)out.write(b,0,n);return out.toString("UTF-8");}
}
