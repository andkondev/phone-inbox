package local.phoneinbox;

import android.content.*;
import android.database.Cursor;
import android.content.res.AssetFileDescriptor;
import android.net.Uri;
import android.provider.OpenableColumns;
import android.webkit.MimeTypeMap;
import java.io.*;
import java.net.*;
import java.util.*;
import javax.net.ssl.HttpsURLConnection;
import javax.net.ssl.SSLException;
import org.json.JSONObject;

public final class Inbox {
    private static final long MAX_BYTES = 10_000_000_000L;
    public interface Progress { void update(int percent); }
    private final Context ctx;
    private final SharedPreferences prefs;
    public Inbox(Context c) {
        ctx = c.getApplicationContext();
        prefs = ctx.getSharedPreferences("pairing",Context.MODE_PRIVATE);
    }
    public boolean paired() { return prefs.contains("device"); }
    public static final class Failure extends Exception {
        public Failure(String message) { super(message); }
    }
    // Restrict the input to content handles granted by Android. Never follow a file path or URL.
    public static List<Uri> files(Intent data) throws Failure {
        ArrayList<Uri> result=new ArrayList<>();
        try {
            String action=data.getAction();
            if (Intent.ACTION_SEND_MULTIPLE.equals(action)) {
                ArrayList<Uri> list=data.getParcelableArrayListExtra(Intent.EXTRA_STREAM);
                if (list!=null) result.addAll(list);
            } else if (Intent.ACTION_SEND.equals(action)) {
                Uri u=data.getParcelableExtra(Intent.EXTRA_STREAM);
                if (u!=null) result.add(u);
            } else if (data.getData()!=null) result.add(data.getData());
            ClipData clip=data.getClipData();
            if(result.isEmpty() && clip!=null)
                for(int i=0;i<clip.getItemCount();i++) result.add(clip.getItemAt(i).getUri());
            if(result.isEmpty()) throw new Failure("No files received. Share a file attachment or choose files below.");
            for(Uri u:result) if(u==null || !"content".equals(u.getScheme()) || u.getAuthority()==null)
                throw new Failure("Choose a file from My Files or Gallery.");
            return result;
        } catch(RuntimeException bad) { throw new Failure("Could not read this selection. Try My Files instead."); }
    }
    private String name(Uri uri) {
        String name=null;
        try(Cursor c=ctx.getContentResolver().query(uri,new String[]{OpenableColumns.DISPLAY_NAME},null,null,null)) {
            if(c!=null && c.moveToFirst()) name=c.getString(0);
        } catch(RuntimeException ignored) {}
        if(name==null || name.isEmpty()) {
            name="File-"+System.currentTimeMillis();
            String type=ctx.getContentResolver().getType(uri);
            String extension=MimeTypeMap.getSingleton().getExtensionFromMimeType(type);
            if(extension!=null) name+="."+extension;
        }
        return name;
    }
    public void pair(String code) throws Failure {
        if(!code.matches("[0-9]{12}")) throw new Failure("Enter all 12 digits from Pair Phone.");
        request(code,null,null,0,null);
    }
    public boolean check() throws Failure {
        if(!paired()) return false;
        request(null,null,null,0,null);
        return paired();
    }
    public String upload(Uri uri) throws Failure { return upload(uri, percent -> {}); }
    public String upload(Uri uri,Progress progress) throws Failure {
        if(!paired()) throw new Failure("Pair with the PC first.");
        File temp=null;
        try {
            String filename=name(uri);
            try(AssetFileDescriptor asset=ctx.getContentResolver().openAssetFileDescriptor(uri,"r")){
                if(asset==null) throw new IOException();
                long length=asset.getLength();
                if(length>MAX_BYTES) throw new Failure("File exceeds 10 GB.");
                try(InputStream in=asset.createInputStream()) {
                    if(length>=0) return request(null,filename,in,length,progress);
                    // A provider backed by a pipe may have no known length. Stage only these
                    // streams so a broken pipe cannot publish an incomplete upload.
                    progress.update(-1);
                    temp=File.createTempFile("transfer-", ".part",ctx.getCacheDir());
                    try(OutputStream out=new FileOutputStream(temp)) {
                        byte[] block=new byte[65536];
                        int n;
                        long total=0;
                        while((n=in.read(block))!=-1) {
                            total+=n;
                            if(total>MAX_BYTES) throw new Failure("File exceeds 10 GB.");
                            out.write(block,0,n);
                        }
                    }
                }
            }
            try(InputStream in=new FileInputStream(temp)){
                return request(null,filename,in,temp.length(),progress);
            }
        } catch(IOException|RuntimeException e) {
            throw new Failure("Cannot read this file. Check phone storage or choose it again.");
        } finally { if(temp!=null) temp.delete(); }
    }
    private String request(String code,String name,InputStream file,long length,Progress progress) throws Failure {
        HttpsURLConnection c=null;
        try {
            String route=code!=null?"/pair":file!=null?"/upload":"/status";
            c=(HttpsURLConnection)new URL(Receiver.ORIGIN+route).openConnection();
            c.setConnectTimeout(8000);
            c.setReadTimeout(90000);
            c.setUseCaches(false);
            c.setInstanceFollowRedirects(false);
            c.setRequestProperty("Origin",Receiver.ORIGIN);
            c.setRequestProperty("X-Inbox","1");
            if(code!=null) c.setRequestProperty("X-Pair",code);
            else c.setRequestProperty("Cookie","__Host-inbox="+prefs.getString("device",""));
            if(file!=null || code!=null) {
                c.setRequestMethod("POST");
                c.setDoOutput(true);
                c.setFixedLengthStreamingMode(length);
                c.setRequestProperty("Content-Type","application/octet-stream");
                if(name!=null) c.setRequestProperty("X-Name",Uri.encode(name));
                try(OutputStream out=c.getOutputStream()) {
                    if(file!=null) {
                        byte[] block=new byte[65536];
                        int n,last=-1;
                        long sent=0;
                        while((n=file.read(block))!=-1) {
                            out.write(block,0,n);
                            sent+=n;
                            int percent=(int)(sent*100/Math.max(1L,length));
                            if(percent!=last) { last=percent; progress.update(percent); }
                        }
                        if(sent!=length) throw new IOException("File size changed");
                    }
                }
            }
            int status=c.getResponseCode();
            if(status==401) {
                prefs.edit().remove("device").commit();
                throw new Failure("Pair this phone again, then resend.");
            }
            if(status==200 && code!=null) {
                String header=c.getHeaderField("Set-Cookie");
                if(header!=null && header.matches("__Host-inbox=[0-9a-f]{64};.*")) {
                    String token=header.substring(header.indexOf('=')+1,header.indexOf(';'));
                    if(prefs.edit().putString("device",token).commit()) return "Paired";
                }
                throw new Failure("Pairing could not be saved. Get a new code.");
            }
            InputStream stream=status>=400?c.getErrorStream():c.getInputStream();
            if(stream==null) throw new IOException();
            JSONObject json;
            try(BufferedReader reader=new BufferedReader(new InputStreamReader(stream,"UTF-8"))) {
                json=new JSONObject(reader.readLine());
            }
            if(file!=null && status==201) return json.getString("saved");
            if(file==null && status==200 && code==null) {
                if(!json.getBoolean("paired")) prefs.edit().remove("device").commit();
                return "Checked";
            }
            throw new Failure(json.optString("message","PC refused this request. Try again."));
        } catch(SSLException e) {
            throw new Failure("Cannot verify the PC’s certificate. Check the phone clock and receiver.");
        } catch(Exception e) {
            if(e instanceof Failure) throw (Failure)e;
            throw new Failure(file!=null?"Save unconfirmed. Check Downloads before retrying. Check home Wi-Fi and VPN local access.":"Can’t reach the PC. Check home Wi-Fi, VPN local access and that the PC is awake.");
        } finally { if(c!=null)c.disconnect(); }
    }
}
