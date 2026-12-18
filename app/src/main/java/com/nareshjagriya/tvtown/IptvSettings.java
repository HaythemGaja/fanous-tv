package com.nareshjagriya.tvtown;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.text.InputType;
import android.view.WindowManager;
import android.widget.*;

import java.util.List;

/**
 * Settings → IPTV sources (.30, #59): the saved-source manager. The list shows each
 * source's name, kind and server host (never a username or password); one tap switches
 * the active source, and Edit/Remove live on the same row's actions. Adding runs the
 * familiar Xtream/M3U forms; connecting saves the new source and switches to it
 * (a reconnect of an already-saved account updates that source in place instead).
 * Removing asks first, then deletes its sealed credentials and its local data.
 */
final class IptvSettings {
    static void show(Activity a) { Access.gate(a,() -> manager(a),"launcher","account"); }

    private static void manager(Activity a) {
        List<IptvAccount.SourceInfo> saved = IptvAccount.sources(a);
        if (saved.isEmpty()) { typeChoice(a, null); return; }
        String active = IptvAccount.activeId(a);
        String[] lines = new String[saved.size()];
        for (int i = 0; i < saved.size(); i++) {
            IptvAccount.SourceInfo s = saved.get(i);
            lines[i] = (s.id.equals(active) ? "✓ " : "") + s.line();
        }
        Access.dialog(a).setTitle("IPTV sources")
                .setItems(lines,(d,i) -> sourceActions(a, saved.get(i)))
                .setNeutralButton("Add source",(d,i) -> typeChoice(a, null))
                .setNegativeButton("Back",null).show();
    }

    private static void sourceActions(Activity a, IptvAccount.SourceInfo info) {
        boolean active = info.id.equals(IptvAccount.activeId(a));
        java.util.List<String> names = new java.util.ArrayList<>();
        if (!active) names.add("Switch to this source");
        names.add("Edit source");
        names.add("Remove source");
        Access.dialog(a).setTitle(info.name)
                .setItems(names.toArray(new String[0]),(d,i) -> {
                    String picked = names.get(i);
                    if (picked.startsWith("Switch")) {
                        if (IptvAccount.switchTo(a, info.id)) {
                            Toast.makeText(a,"Source: " + info.name,Toast.LENGTH_LONG).show();
                            a.recreate();
                        } else {
                            // #133: a refused switch used to dismiss silently to the page
                            // behind, reading as a dead tap; say so and reopen the manager.
                            Toast.makeText(a,"Could not switch source.",Toast.LENGTH_LONG).show();
                            manager(a);
                        }
                    } else if (picked.startsWith("Edit")) {
                        form(a, !info.xtream(), null, null, info.id, null);
                    } else removeSource(a, info);
                })
                .setNegativeButton("Back",(d,i) -> manager(a))
                .setOnCancelListener(d -> manager(a)).show();
    }

    private static void removeSource(Activity a, IptvAccount.SourceInfo info) {
        Access.dialog(a).setTitle("Remove source?")
                .setMessage("Remove " + info.name + " and its saved channels, lists and settings from this TV? The account itself is untouched.")
                .setPositiveButton("Remove",(d,i) -> {
                    if (IptvAccount.remove(a, info.id)) a.recreate();
                    else {
                        Toast.makeText(a,"Could not remove the source.",Toast.LENGTH_LONG).show();   // #133: never a silent reopen
                        manager(a);
                    }
                })
                .setNegativeButton("Back",(d,i) -> manager(a))
                .setOnCancelListener(d -> manager(a)).show();
    }

    private static void typeChoice(Activity a, String editId) {
        // #131: Back steps back to the source manager whenever one exists (adding from
        // the manager included); only a first-ever setup, with nothing saved, dismisses.
        Runnable back = () -> { if (editId != null || !IptvAccount.sources(a).isEmpty()) manager(a); };
        Access.dialog(a).setTitle(editId == null ? "Add an IPTV source" : "Edit source")
                .setItems(new String[]{"Xtream account","M3U playlist and XMLTV guide"},(d,i) -> {
                    form(a, i==1, null, null, editId, null);
                })
                .setNegativeButton("Back",(d,i) -> back.run())
                .setOnCancelListener(d -> back.run()).show();
    }

    static void discovery(Activity a) {
        LinearLayout box = new LinearLayout(a);
        box.setOrientation(LinearLayout.VERTICAL);
        int pad = (int)(24 * a.getResources().getDisplayMetrics().density);
        box.setPadding(pad,pad / 2,pad,0);
        EditText token = field(a,box,"TMDB API read token or v3 key","",InputType.TYPE_TEXT_VARIATION_PASSWORD);
        boolean configured = !Tmdb.token(a).isEmpty();
        token.setHint(configured ? "A TMDB credential is saved" : "Optional");
        TextView status = new TextView(a);
        status.setText("Use your TMDB connection for Airing Today, trending charts, artwork, cast and recommendations. For You also works with local viewing history and JustWatch.");
        box.addView(status);
        AlertDialog.Builder b = Access.dialog(a).setTitle("TMDB connection").setView(box)
                .setPositiveButton("Save",null).setNegativeButton("Back",null);
        if (configured) b.setNeutralButton("Remove TMDB",null);
        AlertDialog d = b.create();
        d.show();
        d.getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
        d.getButton(-1).setOnClickListener(v -> {
            String key = token.getText().toString().trim();
            if (key.isEmpty()) { d.dismiss(); return; }
            if (!key.matches("[a-fA-F0-9]{32}|[A-Za-z0-9_-]+[.][A-Za-z0-9_-]+[.][A-Za-z0-9_-]+")) {
                status.setText("Enter a TMDB read token or a 32-character v3 key."); return;
            }
            saveMetadata(a,d,status,key);
        });
        if (configured) d.getButton(-3).setOnClickListener(v -> saveMetadata(a,d,status,""));
    }

    private static void saveMetadata(Activity a, AlertDialog dialog, TextView status, String value) {
        dialog.getButton(-1).setEnabled(false);
        if (dialog.getButton(-3) != null) dialog.getButton(-3).setEnabled(false);
        status.setText(value.isEmpty() ? "Removing TMDB…" : "Connecting to TMDB…");
        new Thread(() -> {
            String error = null;
            try {
                if (!value.isEmpty()) Tmdb.validate(value);
                Tmdb.save(a,value);
            } catch (Net.Failure failure) {
                error = Tmdb.connectError(failure);   // #121: refused / busy / down / slow, each named
            } catch (Exception failure) {
                error = Secrets.isStorageFailure(failure)
                        ? "This TV could not store the TMDB connection. Free space on the TV, then try again."
                        : "Could not save the TMDB connection. Try again.";
            }
            final String message = error;
            a.runOnUiThread(() -> {
                if (a.isFinishing() || a.isDestroyed() || !dialog.isShowing()) return;
                if (message == null) { dialog.dismiss(); a.recreate(); return; }
                status.setText(message);
                dialog.getButton(-1).setEnabled(true);
                if (dialog.getButton(-3) != null) dialog.getButton(-3).setEnabled(true);
            });
        }, "tmdb-connect").start();
    }

    /**
     * The connect form. In add mode (editId null) it starts blank; in edit mode it prefills the
     * saved source being edited — name, server/playlist, user/guide — with the password left
     * blank meaning "keep the saved one" when server and username are unchanged. A file picked
     * for a playlist reopens this form with the choice kept (see browse()).
     */
    private static void form(Activity a, boolean playlist, String playlistDraft, String guideDraft, String editId, String nameDraft) {
        IptvAccount editing = editId == null ? null : IptvAccount.forSource(a, editId);
        IptvAccount.SourceInfo editingInfo = editId == null ? null : IptvAccount.sourceInfo(a, editId);
        LinearLayout box = new LinearLayout(a);
        box.setOrientation(LinearLayout.VERTICAL);
        int pad = (int)(24 * a.getResources().getDisplayMetrics().density);
        box.setPadding(pad, pad / 2, pad, 0);
        boolean same = editing != null && editing.playlist()==playlist;
        EditText name = field(a,box,"Source name (optional)",
                nameDraft != null ? nameDraft : editingInfo != null ? editingInfo.name : "",InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        EditText server = field(a,box,playlist ? "M3U playlist URL" : "Server",
                playlistDraft != null ? playlistDraft : same ? (playlist ? editing.playlistUrl : editing.client.server) : "",InputType.TYPE_TEXT_VARIATION_URI);

        EditText user = field(a,box,playlist ? "XMLTV guide URL (optional)" : "Username",
                guideDraft != null ? guideDraft : same ? (playlist ? editing.guideUrl : editing.client.user) : "",playlist ? InputType.TYPE_TEXT_VARIATION_URI : InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);

        EditText pass = playlist ? null : field(a,box,editId == null ? "Password" : "Password (blank keeps the saved one)","",InputType.TYPE_TEXT_VARIATION_PASSWORD);
        TextView status = new TextView(a);
        status.setText(playlist ? "Leave the guide blank to use the URL in the playlist header." : "Enter the Xtream login from your TV.");
        box.addView(status);
        ScrollView scroll = new ScrollView(a);
        scroll.addView(box);
        AlertDialog.Builder b = Access.dialog(a).setTitle(playlist ? "M3U and XMLTV" : "Xtream IPTV account").setView(scroll)
                .setPositiveButton("Connect",null).setNegativeButton("Back",null);
        if (editId != null && editingInfo != null) {
            final IptvAccount.SourceInfo removeTarget = editingInfo;
            b.setNeutralButton("Remove source",(d,i) -> removeSource(a, removeTarget));
        }
        AlertDialog d = b.create();
        if (playlist && a instanceof GuardActivity) {
            browse((GuardActivity)a,box,d,server,user,name,editId,true);
            browse((GuardActivity)a,box,d,server,user,name,editId,false);
        }
        d.show();
        d.getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
        d.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
            String s = server.getText().toString(), u = user.getText().toString(), p = pass == null ? "" : pass.getText().toString();
            String sourceName = name.getText().toString();
            // Blank password on an edit with the same server+username keeps the saved password (#59).
            if (!playlist && p.trim().isEmpty() && editing != null && !editing.playlist()) {
                try {
                    String normalized = new XtreamWire(s.trim().isEmpty() ? editing.client.server : s, u, "x").server;
                    if (normalized.equals(editing.client.server) && editing.client.user.equals(u.trim())) p = editing.client.password();
                } catch (RuntimeException invalid) { /* the connect below reports it honestly */ }
            }
            final String effectivePass = p;
            d.setCancelable(false);
            for (int button : new int[]{-1,-2,-3}) d.getButton(button).setEnabled(false);
            for (int i=0;i<box.getChildCount();i++) box.getChildAt(i).setEnabled(false);
            status.setText("Connecting…");
            new Thread(() -> {
                String problem = null;
                try { if (playlist) IptvAccount.connectPlaylist(a,s,u,sourceName); else IptvAccount.connect(a,s,u,effectivePass,sourceName); }
                catch (java.io.IOException | IllegalArgumentException e) { problem = Secrets.setupError(e); }   // #121: plain words, never the raw exception
                catch (RuntimeException e) {
                    // R15: unchecked storage failures (e.g. SQLite full/locked while
                    // indexing the playlist) must surface as honest recovery text,
                    // never escape the worker and strand the dialog on "Connecting…".
                    problem = Secrets.setupError(e);
                }
                final String error = problem;
                a.runOnUiThread(() -> {
                    if (a.isFinishing() || a.isDestroyed() || !Access.active(a)) return;
                    if (error == null) {
                        d.dismiss();
                        android.content.SharedPreferences setup = a.getSharedPreferences("discovery_metadata",0);
                        if (Tmdb.token(a).isEmpty() && !setup.getBoolean("asked_tmdb",false)) {
                            setup.edit().putBoolean("asked_tmdb",true).apply();
                            Access.dialog(a).setTitle("Connect TMDB?")
                                    .setMessage("Use TMDB for movie and series charts and recommendations from your viewing history.")
                                    .setPositiveButton("Connect TMDB",(prompt,which) -> discovery(a))
                                    .setNegativeButton("Later",(prompt,which) -> a.recreate())
                                    .setOnCancelListener(prompt -> a.recreate()).show();
                        } else a.recreate();
                        return;
                    }
                    d.setCancelable(true);
                    for (int button : new int[]{-1,-2,-3}) d.getButton(button).setEnabled(true);
                    for (int i=0;i<box.getChildCount();i++) box.getChildAt(i).setEnabled(true);
                    status.setText(error);
                });
            },"xtream-login").start();
        });
        server.requestFocus();   // #131: land on the first required field, both forms (was Username)
    }

    private static void browse(GuardActivity a,LinearLayout box,AlertDialog dialog,EditText feed,EditText guide,EditText name,String editId,boolean selectFeed) {
        Button choose = new Button(a);
        choose.setText(selectFeed ? "Choose playlist file" : "Choose XMLTV file");
        choose.setOnClickListener(v -> {
            String oldFeed = feed.getText().toString(), oldGuide = guide.getText().toString(), oldName = name.getText().toString();
            dialog.dismiss();
            a.pickFeed(uri -> Access.gate(a,() -> form(a,true,
                    selectFeed && uri != null ? uri : oldFeed,
                    !selectFeed && uri != null ? uri : oldGuide, editId, oldName),"launcher","account"));
        });
        box.addView(choose);
    }

    private static EditText field(Context c, LinearLayout box, String label, String value, int flags) {
        TextView caption = new TextView(c);
        caption.setText(label);
        box.addView(caption);
        EditText input = new EditText(c);
        input.setSingleLine(true);
        input.setInputType(InputType.TYPE_CLASS_TEXT | flags);
        input.setImportantForAutofill(android.view.View.IMPORTANT_FOR_AUTOFILL_NO);
        input.setText(value);
        box.addView(input);
        return input;
    }
}
