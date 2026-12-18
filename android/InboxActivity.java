package local.phoneinbox;

import android.app.*;
import android.content.*;
import android.graphics.*;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Bundle;
import android.text.InputType;
import android.view.*;
import android.widget.*;
import java.util.*;
import java.util.concurrent.*;

public final class InboxActivity extends Activity {
    private final int ink=0xff162544, blue=0xff2657da, muted=0xff506381, green=0xff086b50, red=0xffae342b;
    private final ExecutorService worker=Executors.newSingleThreadExecutor();
    private final List<Uri> selected=new ArrayList<>();
    private Inbox inbox;
    private TextView badge,title,hint,feedback;
    private EditText digits;
    private Button action;
    private LinearLayout results;
    private ProgressBar progress;
    private boolean busy;
    private int dp(int v){ return Math.round(getResources().getDisplayMetrics().density*v); }
    private GradientDrawable shape(int color,int radius){
        GradientDrawable d=new GradientDrawable();
        d.setColor(color); d.setCornerRadius(dp(radius)); return d;
    }
    private LinearLayout column(int padding){
        LinearLayout box=new LinearLayout(this); box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(padding),dp(padding),dp(padding),dp(padding));
        return box;
    }
    private TextView text(LinearLayout parent,String label,int size,int color,boolean bold){
        TextView t=new TextView(this);
        t.setText(label);t.setTextColor(color);t.setTextSize(size);
        if(bold)t.setTypeface(Typeface.create("sans-serif-medium",Typeface.NORMAL));
        t.setLineSpacing(0,1.12f);t.setGravity(Gravity.CENTER);
        parent.addView(t,new LinearLayout.LayoutParams(-1,-2));return t;
    }
    private void gap(LinearLayout p,int height){p.addView(new Space(this),new LinearLayout.LayoutParams(1,dp(height)));}
    @Override public void onCreate(Bundle state){
        super.onCreate(state);
        inbox=new Inbox(this);
        ScrollView scroll=new ScrollView(this);
        scroll.setClipToPadding(false);
        scroll.setOnApplyWindowInsetsListener((v,i)->{
            v.setPadding(i.getSystemWindowInsetLeft(),i.getSystemWindowInsetTop(),
                i.getSystemWindowInsetRight(),i.getSystemWindowInsetBottom()); return i;
        });
        if(android.os.Build.VERSION.SDK_INT>=30) getWindow().setDecorFitsSystemWindows(false);
        LinearLayout page=column(20);
        scroll.addView(page);
        setContentView(scroll);
        LinearLayout header=new LinearLayout(this);
        header.setGravity(Gravity.CENTER_VERTICAL);page.addView(header);
        ImageView icon=new ImageView(this);icon.setImageDrawable(getApplicationInfo().loadIcon(getPackageManager()));
        header.addView(icon,dp(40),dp(40));
        TextView brand=text(header,"Phone Inbox",20,ink,true);
        brand.setLayoutParams(new LinearLayout.LayoutParams(0,-2,1));
        brand.setGravity(Gravity.START);brand.setPadding(dp(10),0,0,0);
        badge=text(header,"",13,green,true);
        badge.setLayoutParams(new LinearLayout.LayoutParams(-2,-2));badge.setPadding(dp(12),dp(6),dp(12),dp(6));
        gap(page,28);
        LinearLayout card=column(22); card.setBackground(shape(Color.WHITE,24));page.addView(card);
        ImageView art=new ImageView(this);
        art.setImageResource(R.drawable.folder);art.setBackground(shape(blue,26));
        LinearLayout.LayoutParams size=new LinearLayout.LayoutParams(dp(96),dp(96));size.gravity=Gravity.CENTER_HORIZONTAL;
        card.addView(art,size);gap(card,18);
        title=text(card,"",25,ink,true);gap(card,8);
        hint=text(card,"",16,muted,false);gap(card,20);
        digits=new EditText(this);
        digits.setInputType(InputType.TYPE_CLASS_NUMBER);digits.setHint("12-digit pairing code");
        digits.setGravity(Gravity.CENTER);digits.setSingleLine(true);digits.setSaveEnabled(false);
        card.addView(digits,-1,dp(56));
        action=new Button(this);action.setAllCaps(false);action.setTextColor(Color.WHITE);action.setTextSize(17);
        action.setBackground(shape(blue,16));action.setElevation(0);action.setFilterTouchesWhenObscured(true);
        card.addView(action,-1,dp(56));
        progress=new ProgressBar(this,null,android.R.attr.progressBarStyleHorizontal);
        progress.setIndeterminate(true);progress.setVisibility(View.GONE);card.addView(progress,-1,dp(10));
        gap(card,12);text(card,"Any file type  ·  Up to 10 GB per file",13,muted,false);
        gap(page,20);text(page,"Saving to your PC",14,muted,false);
        text(page,"Downloads",18,ink,true);gap(page,18);
        feedback=text(page,"",16,ink,true);feedback.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        results=column(0);page.addView(results);
        action.setOnClickListener(v->{
            if(busy)return;
            if(!inbox.paired()) pair();
            else if(selected.isEmpty()) pick();
            else send();
        });
        String a=getIntent().getAction();
        if(state==null && (Intent.ACTION_SEND.equals(a)||Intent.ACTION_SEND_MULTIPLE.equals(a))) receive(getIntent(),false);
        else {
            if(state!=null) feedback.setText(state.getString("note",""));
            refresh();
        }
    }
    private void refresh(){
        boolean paired=inbox.paired();
        badge.setText(paired?"Paired":"Setup");
        badge.setBackground(shape(paired?0xffd7f6eb:0xffe3eafa,24));
        badge.setTextColor(paired?green:blue);
        digits.setVisibility(paired?View.GONE:View.VISIBLE);
        title.setText(!paired?"Pair with your PC":selected.isEmpty()?"Send to your PC":
            selected.size()==1?"1 file ready":selected.size()+" files ready");
        hint.setText(!paired?"Open Pair Phone on your PC desktop and enter the one-time code.":
            selected.isEmpty()?"Select files to send immediately, or share from Gallery or My Files.":
            "Send the selected files to Downloads over your home Wi-Fi.");
        action.setText(!paired?"Pair this phone":selected.isEmpty()?"Choose files":"Send to PC");
    }
    private void busy(boolean value){
        if(value)progress.setIndeterminate(true);
        busy=value;action.setEnabled(!value);digits.setEnabled(!value);action.setAlpha(value?.55f:1f);
        progress.setVisibility(value?View.VISIBLE:View.GONE);
        if(value)getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        else getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
    }
    private void pair(){
        final String code=digits.getText().toString().trim();
        busy(true);
        worker.execute(()->{
            try{
                inbox.pair(code);
                runOnUiThread(()->{digits.setText("");busy(false);refresh();feedback.setText("");});
            } catch(Inbox.Failure e){runOnUiThread(()->{busy(false);error(e.getMessage());});}
        });
    }
    private void error(String msg){feedback.setTextColor(red);feedback.setText(msg);}
    private void pick(){
        Intent i=new Intent(Intent.ACTION_GET_CONTENT).setType("*/*").addCategory(Intent.CATEGORY_OPENABLE);
        i.putExtra(Intent.EXTRA_ALLOW_MULTIPLE,true);
        try{startActivityForResult(i,12);}catch(ActivityNotFoundException e){error("Open My Files and share files to Phone Inbox.");}
    }
    @Override protected void onActivityResult(int request,int result,Intent data){
        super.onActivityResult(request,result,data);
        if(request==12 && result==RESULT_OK && data!=null)receive(data,true);
    }
    private void receive(Intent data,boolean chosen){
        try{
            selected.clear();selected.addAll(Inbox.files(data));
            results.removeAllViews();feedback.setText("");refresh();
            if(chosen && inbox.paired())send();
        } catch(Inbox.Failure e){refresh();error(e.getMessage());}
    }
    private void send(){
        final ArrayList<Uri> items=new ArrayList<>(selected);selected.clear();
        results.removeAllViews();busy(true);feedback.setTextColor(ink);
        worker.execute(()->{
            int count=0;
            for(int i=0;i<items.size();i++){
                final int number=i+1;
                final String label=number+" of "+items.size();
                runOnUiThread(()->{
                    progress.setIndeterminate(true);
                    feedback.setText("Sending "+label+" · Keep this open");
                });
                try{
                    String saved=inbox.upload(items.get(i),percent->runOnUiThread(()->{
                        progress.setIndeterminate(percent<0);
                        if(percent>=0) progress.setProgress(percent);
                        feedback.setText(percent<0?"Preparing "+label:
                            percent>=100?"Saving "+label+"…":"Sending "+label+" · "+percent+"%");
                    }));
                    count++;
                    runOnUiThread(()->row("Saved   "+saved,green));
                } catch(Inbox.Failure e) {
                    runOnUiThread(()->row("File "+number+" · "+e.getMessage(),red));
                    if(!inbox.paired())break;
                }
            }
            final int saved=count;
            runOnUiThread(()->{
                busy(false);refresh();feedback.setTextColor(saved==items.size()?green:red);
                feedback.setText(saved+" of "+items.size()+" saved");
            });
        });
    }
    private void row(String label,int color){
        gap(results,10);TextView t=text(results,label,15,color,true);
        t.setBackground(shape(Color.WHITE,14));t.setGravity(Gravity.START);
        t.setPadding(dp(16),dp(14),dp(16),dp(14));
    }
    @Override protected void onSaveInstanceState(Bundle out){
        out.putString("note",busy?"Check Downloads before sending again.":feedback.getText().toString());
        super.onSaveInstanceState(out);
    }
    @Override protected void onDestroy(){worker.shutdown();super.onDestroy();}
}
