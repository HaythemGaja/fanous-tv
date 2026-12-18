package com.nareshjagriya.tvtown;

import android.content.Context;
import android.view.Gravity;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.Toast;
import androidx.media3.common.MediaItem;
import androidx.media3.common.PlaybackException;
import androidx.media3.common.Player;
import androidx.media3.exoplayer.ExoPlayer;
import androidx.media3.ui.PlayerView;

/** One foreground in-app video surface shared by Home, Discover, title details and the guide. Main thread only. */
@androidx.media3.common.util.UnstableApi
final class BrowsePlayer {
    private static ExoPlayer player;
    private static IptvProgress item;
    private static GuardActivity host;
    private static PlayerView view;
    // #97: the mini-player's keep-awake hold, driven onto whichever host shows it now.
    private static final KeepAwake.Gate awake = new KeepAwake.Gate();
    private static Player.Listener awakeListener;
    private static boolean fallbackTried;   // #114: the mini-player's one relay-to-direct replay
    private static PlaybackError miniRelayFailure;   // #122: the cause the relay named for this URL
    // #133: the mini-player's mid-play stall watch (#114's rule, absent here until now):
    // a stream that framed and then sends nothing froze the corner pane forever — no
    // spinner (this PlayerView never shows one), no error, no recovery, unlike the full
    // player and the Live TV preview which both poll. A stall runs the failMini recovery.
    private static final StallWatch stallWatch = new StallWatch();
    private static long stallGeneration;
    private static final android.os.Handler stallHandler = new android.os.Handler(android.os.Looper.getMainLooper());
    private static final Runnable stallTick = BrowsePlayer::stallTickRun;

    /** One stall poll (#133): the same body the full player's stallTick runs. */
    private static void stallTickRun() {
        if (player == null || item == null) return;
        if (SleepHost.generation() != stallGeneration) {   // slept and woke: start the fuse afresh
            stallGeneration = SleepHost.generation();
            stallWatch.reset();
        }
        boolean intent = player.getPlayWhenReady() && player.getPlaybackState() != Player.STATE_ENDED;
        if (stallWatch.poll(android.os.SystemClock.uptimeMillis(), player.getCurrentPosition(), intent)) {
            failMini(PlaybackError.stalled());   // relay-direct once, else close and name it
            return;
        }
        stallHandler.postDelayed(stallTick, StallWatch.POLL_MS);
    }
    static boolean active() { return player!=null; }
    static void begin(GuardActivity a,IptvProgress p) {
        close();
        IptvAccount account=IptvAccount.get(a);
        if(p==null || account==null || !account.scope.equals(p.scope)
                || !Access.playbackAllowed(a,p.scope,Iptv.LIVE,p.id,p.category,0)){LiveSession.clear();return;}
        player=LiveSession.take(account,p.id);
        if(player==null)return;
        LiveSession.claim(player, account, Iptv.LIVE, p.id);
        fallbackTried=false;
        miniRelayFailure=null;   // #122
        awakeListener=new Player.Listener(){
            @Override public void onIsPlayingChanged(boolean playing){
                if(host!=null)KeepAwake.drive(host.getWindow(),awake,playing);   // #97
                if(playing)miniRelayFailure=null;   // #122: framed — the failure story is over
            }
            // #114: a dead mini stream ends here — relay-direct replay once, else an honest
            // close. Without this the corner pane froze on its last frame in silence.
            // #122: name the cause. Against the relay's own URL the relay names it.
            @Override public void onPlayerError(PlaybackException error){failMini(player!=null&&LiveRelayManager.activeFor(player)?PlaybackError.unknown():PlaybackError.fromExoCode(error.errorCode,error));}
            @Override public void onPlaybackStateChanged(int state){
                if(state==Player.STATE_ENDED)failMini(PlaybackError.ended());
            }
        };
        player.addListener(awakeListener);
        item=p;attach(a);
        // Sleep policy (R3): the minimized player pauses on expiry.
        SleepHost.register(SleepPolicy.Surface.MINIMIZED, () -> { if (player != null) player.pause(); });
        if(player!=null)player.play();
        startStallWatch();   // #133
    }

    /** (Re)arms the mini-player stall poll with a fresh fuse (#133). Main thread only. */
    private static void startStallWatch() {
        stallWatch.reset();
        stallGeneration = SleepHost.generation();
        stallHandler.removeCallbacks(stallTick);
        stallHandler.postDelayed(stallTick, StallWatch.POLL_MS);
    }
    static void attach(GuardActivity a) {
        if(player==null || !a.inFront())return;
        if(a instanceof IptvPlayback)return;
        IptvAccount account=IptvAccount.get(a);
        if(account==null || !account.scope.equals(item.scope) || !Access.permitted(a,a.accessKeys())
                || !Access.playbackAllowed(a,item.scope,Iptv.LIVE,item.id,item.category,0)) {close();return;}
        if(!(a instanceof MainActivity || a instanceof TitleActivity || a instanceof DiscoverActivity || a instanceof GuideActivity)){close();return;}
        FrameLayout root=a.findViewById(android.R.id.content);
        if(root==null || host==a && view!=null && view.getParent()==root)return;
        if(host!=null && host!=a)KeepAwake.apply(host.getWindow(),false);   // #97: the hold moves with the mini-player
        detach();host=a;
        view=new PlayerView(a);view.setUseController(false);view.setFocusable(false);view.setDescendantFocusability(ViewGroup.FOCUS_BLOCK_DESCENDANTS);
        SubtitleStyles.apply(view.getSubtitleView(), SubtitleStyles.effective(a, item));
        view.setOnClickListener(v->full(a));view.setPlayer(player);
        int w=a.getResources().getDisplayMetrics().widthPixels/4;
        root.addView(view,new FrameLayout.LayoutParams(w,w*9/16,Gravity.BOTTOM|Gravity.END));
        boolean playing=player.isPlaying();   // #97: this host's window takes the hold now
        awake.update(playing);
        KeepAwake.apply(a.getWindow(),playing);
    }
    private static void detach(){
        if(view!=null){view.setPlayer(null);if(view.getParent() instanceof ViewGroup)((ViewGroup)view.getParent()).removeView(view);}
        view=null;host=null;
    }
    static void stopped(GuardActivity a){if(host==a)close();}

    /**
     * #128 (#118(b)): the mini-player re-checked at once after a lock or Guest
     * change, instead of only when its host next attaches. A target the gate
     * would now refuse (hidden, kids-denied, or locked ungranted) stops here
     * with the same honest sentence its start would have got; anything still
     * permitted keeps playing untouched. Main thread only, like the rest.
     */
    static void recheck(Context c){
        if(android.os.Looper.myLooper()!=android.os.Looper.getMainLooper()){
            new android.os.Handler(android.os.Looper.getMainLooper()).post(()->recheck(c));return;
        }
        if(player==null||item==null)return;
        // #129: a different source is active now (switched, removed or replaced) —
        // name that plainly instead of the gate's hidden-title sentence below.
        IptvAccount active=IptvAccount.get(c);
        if(active==null||!active.scope.equals(item.scope)){
            close();
            Toast.makeText(c,"That source is no longer active.",Toast.LENGTH_LONG).show();
            return;
        }
        PlaybackGate.Decision d=Access.playbackCheck(c,item.scope,Iptv.LIVE,item.id,item.category,0);
        if(PlaybackGate.allowed(d))return;
        close();
        String text=d==PlaybackGate.Decision.DENY_KIDS?"Not available in Guest mode."
                :d==PlaybackGate.Decision.DENY_HIDDEN?"This title is hidden.":"This channel is locked.";
        Toast.makeText(c,text,Toast.LENGTH_LONG).show();
    }
    static void close(){
        stallHandler.removeCallbacks(stallTick);   // #133
        stallWatch.reset();   // #133
        SleepHost.unregister(SleepPolicy.Surface.MINIMIZED);
        if(player!=null && awakeListener!=null)player.removeListener(awakeListener);
        awakeListener=null;
        if(host!=null)KeepAwake.drive(host.getWindow(),awake,false);   // #97
        detach();
        if(player!=null)LiveSession.release(player);player=null;item=null;
    }
    static boolean same(Catalog.Title t){return player!=null && Iptv.LIVE.equals(t.type) && item.id==t.id && item.scope.equals(t.iptvScope);}

    /** The mini stream failed (#114/#122): replay the same channel direct once when it rode the relay, else close and name the cause. */
    private static void failMini(PlaybackError cause){
        if(player==null||item==null)return;
        LiveRelay relay=LiveRelayManager.current();
        if(fallbackTried||relay==null||!LiveRelayManager.activeFor(player)||relay.directUrl()==null){
            GuardActivity h=host;
            PlaybackError failure=PlaybackError.prefer(cause,miniRelayFailure);   // #122
            close();
            if(h!=null)Toast.makeText(h,failure.sentence(),Toast.LENGTH_LONG).show();
            return;
        }
        fallbackTried=true;
        String direct=relay.directUrl();
        miniRelayFailure=relay.upstreamFailure();   // #122: same URL — keep its named cause
        LiveRelayManager.noteFailure(player,item.scope,Iptv.LIVE,item.id,direct);   // stops the relay first: one stream at a time
        player.setMediaItem(MediaItem.fromUri(direct));
        player.prepare();
        player.play();
        startStallWatch();   // #133: the direct replay gets its own stall fuse, like the full player's
    }
    static void full(GuardActivity a){
        if(player==null)return;
        stallHandler.removeCallbacks(stallTick);   // #133: the full player arms its own watches
        stallWatch.reset();   // #133
        IptvProgress p=item;
        player.removeListener(awakeListener);awakeListener=null;   // #97: full screen drives its own window now
        KeepAwake.drive(a.getWindow(),awake,false);
        detach();LiveSession.park(player,IptvAccount.get(a),p.id);player=null;item=null;
        IptvPlayback.launch(a,p,false);
    }
    static void menu(GuardActivity a){
        Access.dialog(a).setTitle(item.name).setItems(new String[]{"Full-screen channel","Close mini-player"},(d,i)->{
            if(i==0)full(a);else close();
        }).show();
    }
}
