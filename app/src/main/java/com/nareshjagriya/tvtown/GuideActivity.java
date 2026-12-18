package com.nareshjagriya.tvtown;

import android.app.Activity;
import android.content.*;
import android.os.Bundle;
import android.graphics.Color;
import android.view.*;
import android.widget.*;
import java.util.*;
import java.util.concurrent.ExecutorService;

/** A shared two-hour timeline. Every channel uses the same time axis. */
@androidx.media3.common.util.UnstableApi
public final class GuideActivity extends GuardActivity {
    static void open(Context c,Catalog.Title channel) {
        Intent intent=new Intent(c,GuideActivity.class);
        if(channel!=null) intent.putExtra("id",channel.id).putExtra("scope",channel.iptvScope);
        c.startActivity(intent);
    }
    @Override String[] accessKeys() { return new String[]{"launcher","guide","live"}; }
    private final ExecutorService work=Work.pool(1);
    private final ArrayList<Catalog.Title> channels=new ArrayList<>();
    private LinearLayout root,table;
    private long from;
    private int offset;
    private volatile int revision;
    private IptvAccount account;
    private static final int COUNT=8;
    private static final long WINDOW=2*GuideData.HOUR, STEP=GuideData.HOUR/2;
    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        from=state==null?System.currentTimeMillis()/STEP*STEP:state.getLong("from");
        offset=state==null?-1:state.getInt("offset");
        root=new LinearLayout(this); root.setOrientation(LinearLayout.VERTICAL); root.setBackgroundColor(0xff121420);
        LinearLayout nav=new LinearLayout(this);root.addView(nav);
        button(nav,"Earlier",()->{from-=WINDOW;load();});
        button(nav,"Now",()->{from=System.currentTimeMillis()/STEP*STEP;load();});
        button(nav,"Later",()->{from+=WINDOW;load();});
        button(nav,"Previous channels",()->{offset=Math.max(0,offset-COUNT);load();});
        button(nav,"Next channels",()->{if(offset+COUNT<channels.size()){offset+=COUNT;load();}});
        ScrollView scroll=new ScrollView(this); root.addView(scroll);
        table=new LinearLayout(this); table.setOrientation(LinearLayout.VERTICAL);scroll.addView(table);setContentView(root);
    }
    @Override void accessReady() {
        IptvAccount active=IptvAccount.get(this);
        if(active==null || getIntent().hasExtra("scope") && !active.scope.equals(getIntent().getStringExtra("scope"))) { finish();return; }
        account=active;load();
    }
    private void button(LinearLayout row,String name,Runnable click) {
        Button b=new Button(this);b.setText(name);b.setAllCaps(false);b.setOnClickListener(v->click.run());
        row.addView(b,new LinearLayout.LayoutParams(0,-2,1));
    }
    private TextView text(String label) {
        TextView view=new TextView(this);view.setText(label);view.setPadding(8,8,8,8);view.setTextColor(Color.WHITE);
        view.setGravity(Gravity.CENTER_VERTICAL);return view;
    }
    private void load() {
        final int ticket=++revision, page=offset;
        final long start=from;
        table.removeAllViews(); table.addView(text("Loading guide…"));
        work.execute(()->{
            try {
                if(ticket!=revision)return;
                Iptv db=Iptv.get(this); List<Catalog.Title> list=db.liveChannels();
                list.removeIf(t->!Access.permitted(this,Access.content(t.iptvScope,t.type,t.id,t.iptvGroup)));
                int first=Math.min(Math.max(0,page),Math.max(0,(list.size()-1)/COUNT*COUNT));
                if(page<0) for(int i=0;i<list.size();i++) if(list.get(i).id==getIntent().getIntExtra("id",-1)){first=i/COUNT*COUNT;break;}
                final int actual=first;
                List<Catalog.Title> visible=list.subList(first,Math.min(list.size(),first+COUNT));
                Map<Integer,List<GuideData.Program>> rows=new HashMap<>();
                for(Catalog.Title t:visible) {
                    if(ticket!=revision || Thread.currentThread().isInterrupted())return;

                    rows.put(t.id,db.guide.rows(db,t,start,start+WINDOW));
                }
                runOnUiThread(()->{
                    if(ticket!=revision || !inFront() || account!=IptvAccount.get(this) || !Access.permitted(this,accessKeys()))return;
                    channels.clear(); channels.addAll(list);offset=actual;table.removeAllViews();
                    if(list.isEmpty()){table.addView(text("No visible channels in this account."));return;}
                    int width=getResources().getDisplayMetrics().widthPixels;
                    int labelWidth=width/5, track=width-labelWidth;
                    LinearLayout ticks=new LinearLayout(this);table.addView(ticks);
                    ticks.addView(text(java.text.DateFormat.getDateInstance().format(new Date(start))),labelWidth,-2);
                    for(int i=0;i<4;i++)ticks.addView(text(clock(start+i*STEP)),track/4,-2);
                    for(Catalog.Title t:visible) renderRow(t,rows.get(t.id),start,labelWidth,track);
                });
                if (ticket != revision) return;
                db.guide.refresh(db);
                for(int i=0;i<visible.size();i++){
                    if(ticket!=revision || Thread.currentThread().isInterrupted())return;
                    Catalog.Title t=visible.get(i);
                    db.guide.loadChannel(db,t,start,start+WINDOW);
                    List<GuideData.Program> fallback=db.guide.rows(db,t,start,start+WINDOW);
                    int index=i+1;
                    if(!sameSchedule(rows.get(t.id), fallback))runOnUiThread(()->{
                        if(ticket!=revision || !inFront() || account!=IptvAccount.get(this) || index>=table.getChildCount())return;
                        int width=getResources().getDisplayMetrics().widthPixels;
                        View oldRow = table.getChildAt(index);
                        View selected = oldRow.findFocus();
                        Object tag = selected == null ? null : selected.getTag();
                        table.removeViewAt(index);
                        renderRow(t,fallback,start,width/5,width-width/5,index);
                        if (tag != null) {
                            View row = table.getChildAt(index);
                            View replacement = row.findViewWithTag(tag);
                            if (replacement == null) replacement = row.findViewWithTag("channel");
                            if (replacement != null) replacement.requestFocus();
                        }
                    });
                }
            } catch(Exception e){runOnUiThread(()->{if(ticket==revision){table.removeAllViews();table.addView(text("Guide unavailable. Select Now to retry."));}});}
        });
    }
    private static boolean sameSchedule(List<GuideData.Program> old, List<GuideData.Program> fresh) {
        if (old.size() != fresh.size()) return false;
        for (int i = 0; i < old.size(); i++) {
            GuideData.Program a = old.get(i), b = fresh.get(i);
            if (a.start != b.start || a.end != b.end || a.archiveFlag != b.archiveFlag || !a.title.equals(b.title)) return false;
        }
        return true;
    }

    private String clock(long t){return java.text.DateFormat.getTimeInstance(java.text.DateFormat.SHORT).format(new Date(t));}
    private void renderRow(Catalog.Title t,List<GuideData.Program> rows,long start,int width,int track) {
        renderRow(t,rows,start,width,track,-1);
    }
    private void renderRow(Catalog.Title t,List<GuideData.Program> rows,long start,int width,int track,int index) {
        LinearLayout row=new LinearLayout(this);table.addView(row,index);
        Button tune=new Button(this);tune.setText(t.title);tune.setAllCaps(false);tune.setMaxLines(2);
        tune.setTag("channel");
        tune.setOnClickListener(v->IptvPlayback.open(this,t));row.addView(tune,width,-2);
        FrameLayout lane=new FrameLayout(this);row.addView(lane,new LinearLayout.LayoutParams(track,-1));
        if(rows.isEmpty())lane.addView(text("No listings"));
        for(GuideData.Program p:rows) {
            long left=Math.max(0,p.start-start),right=Math.min(WINDOW,p.end-start);
            Button cell=new Button(this);
            boolean replay = account != null && !account.playlist() && p.catchup(t.archiveDays,System.currentTimeMillis());
            cell.setText(replay ? "↶ " + p.label() : p.label());cell.setAllCaps(false);cell.setMaxLines(2);
            cell.setTag(p.start);
            cell.setOnClickListener(v->select(this,t,p));
            FrameLayout.LayoutParams pos=new FrameLayout.LayoutParams(Math.max(1,(int)((right-left)*track/WINDOW)),-1);
            pos.leftMargin=(int)(left*track/WINDOW);lane.addView(cell,pos);
        }
    }
    static void select(Activity a,Catalog.Title t,GuideData.Program p) {
        long now=System.currentTimeMillis();
        android.app.AlertDialog.Builder d=Access.dialog(a).setTitle(p.title).setMessage(t.title+"  ·  "+p.clock()).setNegativeButton("Back",null);
        if(p.current(now))d.setPositiveButton("Watch live",(x,y)->IptvPlayback.open(a,t));
        else if(p.catchup(t.archiveDays,now))d.setPositiveButton("Watch catch-up",(x,y)->IptvPlayback.archive(a,t,p));
        d.show();
    }
    @Override protected void onSaveInstanceState(Bundle b){super.onSaveInstanceState(b);b.putLong("from",from);b.putInt("offset",offset);}
    @Override protected void onStop(){revision++;super.onStop();}
    @Override protected void onDestroy(){revision++;work.shutdownNow();super.onDestroy();}
}
