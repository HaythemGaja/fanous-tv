package com.nareshjagriya.tvtown;

import android.app.*;
import android.content.*;
import android.content.pm.*;
import java.util.*;

/** Launcher features, installed apps and individual IPTV restrictions, all editable with a remote. */
final class Customize {
    static final Map<String,String> settings = new LinkedHashMap<>();
    static void rememberSettings(GlassSheet sheet) {
        settings.clear();
        if (sheet.sectionRows == null) return;
        for (List<GlassSheet.Row> section : sheet.sectionRows) for (GlassSheet.Row row : section) {
            if (row.tag instanceof String)
                SettingsCatalog.remember(settings,(String) row.tag,row.label,
                        row.kind == GlassSheet.ACTION || row.kind == GlassSheet.VALUE || row.kind == GlassSheet.CHECK);
        }
    }
    static void open(Activity a) { open(a,null); }
    /** {@code afterClose} runs when the top menu dismisses (#66: the caller's row re-reads its state then). */
    static void open(Activity a,Runnable afterClose) { Access.admin(a,() -> menu(a,afterClose)); }
    /**
     * #130: the Parental controls rows, in menu order — pure, so the construction (which
     * rows exist, and that the pattern rows lead) is unit-testable without a dialog.
     * Change and Remove come first now: they used to sit fifth and seventh, below the fold
     * of the small dialog on the owner's TV, where an owner who never scrolled the list
     * found no way to reset or remove the pattern at all.
     */
    static List<String> menuLabels(boolean patternSet) {
        List<String> labels = new ArrayList<>();
        labels.add(patternSet ? "Change lock pattern" : "Create lock pattern");
        if (patternSet) {
            labels.add("Remove lock pattern");
            labels.add("Relock protected features");
        }
        labels.add("Launcher restrictions");
        labels.add("Installed apps");
        labels.add("Content restrictions");
        labels.add("Individual settings");
        return labels;
    }

    private static void menu(Activity a,Runnable afterClose) {
        boolean patternSet = Access.hasPin(a);
        List<String> options = new ArrayList<>(menuLabels(patternSet));
        List<Runnable> actions = new ArrayList<>();
        // #55/#130: changing the pattern verifies the current one on its own (never on a
        // stale visit) and then asks choose + confirm; removing verifies, confirms, then
        // clears the verifier and every lock. Both flows live in Access, shared with the
        // Settings rows beside Parental controls.
        actions.add(() -> Access.changePattern(a,() -> menu(a,afterClose),() -> menu(a,afterClose)));
        if (patternSet) {
            actions.add(() -> Access.removePatternFlow(a,() -> a.recreate(),() -> menu(a,afterClose)));
            actions.add(() -> { Access.forget(); a.recreate(); });
        }
        actions.add(() -> features(a,afterClose));
        actions.add(() -> apps(a,afterClose));
        actions.add(() -> rules(a,afterClose));
        actions.add(() -> {
            List<String[]> rows = new ArrayList<>();
            for (Map.Entry<String,String> s : settings.entrySet()) rows.add(new String[]{"setting/"+s.getKey(),s.getValue()});
            choose(a,"Individual settings",rows,() -> menu(a,afterClose));
        });
        // #99: one short line under the title (the migration warning when it applies), so
        // the option rows stay visible on the smallest dialog.
        String migrationNote = Access.migrationPending(a)
                ? "Old PIN unusable — create a new pattern to reopen controls."
                : "Protects this app only, not the TV home screen.";
        Access.dialog(a).setTitle("Parental controls")
                .setMessage(migrationNote)
                .setItems(options.toArray(new String[0]),(d,i) -> {
                    if (i >= 0 && i < actions.size()) actions.get(i).run();
                    else a.recreate();
                }).setNegativeButton("Back",null)
                .setOnDismissListener(d -> { if (afterClose != null) afterClose.run(); }).show();
    }

    private static void features(Activity a,Runnable afterClose) {
        List<String[]> list = new ArrayList<>(Arrays.asList(Access.FEATURES));
        choose(a,"Launcher restrictions",list,() -> menu(a,afterClose));
    }
    private static void apps(Activity a,Runnable afterClose) {
        List<String[]> entries = new ArrayList<>();
        Intent intent = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LEANBACK_LAUNCHER);
        for (ResolveInfo r : a.getPackageManager().queryIntentActivities(intent,0)) {
            if (r.activityInfo != null && !r.activityInfo.packageName.equals(a.getPackageName()))
                entries.add(new String[]{"app/"+r.activityInfo.packageName,r.loadLabel(a.getPackageManager()).toString()});
        }
        entries.sort(Comparator.comparing(x -> x[1],String.CASE_INSENSITIVE_ORDER));
        choose(a,"Installed apps",entries,() -> menu(a,afterClose));
    }
    /**
     * The lock management list (.30, #56): every named restriction — locked or hidden titles,
     * whole categories and whole lists — in one place, each unlocking from its own row behind
     * the same pattern gate that opened Parental controls. Rows are named when the lock is set
     * (see {@link #edit} and Access.setCategoryLock/setListLock), so they read in plain words.
     */
    private static void rules(Activity a,Runnable afterClose) {
        List<String[]> entries = new ArrayList<>();
        for (Map.Entry<String,?> e : Access.prefs(a).getAll().entrySet()) {
            if (e.getKey().startsWith("name/") && e.getValue() instanceof String)
                entries.add(new String[]{e.getKey().substring(5),(String)e.getValue()});
        }
        entries.sort(Comparator.comparing(x -> x[1],String.CASE_INSENSITIVE_ORDER));
        if (entries.isEmpty()) {
            Access.dialog(a).setTitle("Content restrictions")
                .setMessage("Nothing is locked or hidden yet. Open a channel, movie or series and choose Restrictions to lock that title, its whole category, or a list it sits in.")
                .setPositiveButton("Back",(d,i) -> menu(a,afterClose)).setOnCancelListener(d -> menu(a,afterClose)).show();
        } else choose(a,"Content restrictions",entries,() -> menu(a,afterClose));
    }
    private static void choose(Activity a,String title,List<String[]> entries,Runnable back) {
        String[] names = new String[entries.size()];
        for (int i=0;i<names.length;i++) {
            String[] row = entries.get(i);
            names[i] = row[1] + (Access.hidden(a,row[0]) ? "   ·   Hidden" : Access.locked(a,row[0]) ? "   ·   Pattern" : "");
        }
        Access.dialog(a).setTitle(title).setItems(names,(d,i) -> edit(a,entries.get(i),() -> choose(a,title,entries,back)))
                .setNegativeButton("Back",(d,i) -> back.run()).setOnCancelListener(d -> back.run()).show();
    }
    static void episode(Activity a,IptvProgress ep) {
        Access.admin(a,() -> edit(a,new String[]{Access.title(ep.scope,"episode",ep.id),ep.name},a::recreate));
    }
    /**
     * One title's Restrictions (.30, #56): the title itself, its whole category (by cleaned
     * name, falling back to the legacy catalog-id key only when the catalog carries no group
     * name), and each lockable list the title currently sits in — watchlist, My Channels.
     * Each scope locks and unlocks on its own; none silently touches another.
     */
    static void content(Activity a,Catalog.Title t) {
        Access.admin(a,() -> {
            List<String[]> entries = new ArrayList<>();
            entries.add(new String[]{Access.title(t.iptvScope,t.type,t.id),t.title});
            boolean named = t.iptvGroupName != null && !t.iptvGroupName.isEmpty()
                    && !t.iptvGroupName.equals("Group " + t.iptvGroup);
            entries.add(new String[]{named ? Access.groupName(t.iptvScope,t.type,t.iptvGroupName)
                    : Access.group(t.iptvScope,t.type,t.iptvGroup), Iptv.label(t.type)+" · "+t.iptvGroupName});
            Library.Entry listed = Library.get(a,t);
            if (listed != null && listed.status == Library.WANT)
                entries.add(new String[]{Access.list(t.iptvScope,LockRules.WATCHLIST), LockRules.listLabel(LockRules.WATCHLIST)});
            if (Iptv.LIVE.equals(t.type) && ChannelOrder.pinned(a,t.iptvScope,t))
                entries.add(new String[]{Access.list(t.iptvScope,LockRules.MYCHANNELS), LockRules.listLabel(LockRules.MYCHANNELS)});
            choose(a,"Restrictions",entries,a::recreate);
        });
    }
    private static void edit(Activity a,String[] row,Runnable back) {
        String key = row[0];
        // The settings entry stays reachable so the owner can restore hidden features.
        boolean hide = key.startsWith("app/") || key.startsWith("title/") || key.startsWith("group/")
                || key.startsWith("groupname/")
                || Arrays.asList("featured","movie","tv","live","resume","list","random","guide").contains(key);
        String[] choices = hide ? new String[]{"Available","Require pattern","Hide"} : new String[]{"Available","Require pattern"};
        int selected = Access.hidden(a,key) ? 2 : Access.locked(a,key) ? 1 : 0;
        // #68: the pick is staged behind a visible Done. Picking only moves the radio;
        // Done applies it (creating a pattern first when locking with none set, as always),
        // and Back applies nothing — the dialog no longer closes-and-saves on the first OK.
        DialogConfirm.StagedChoice staged = new DialogConfirm.StagedChoice(selected);
        Access.dialog(a).setTitle(row[1]).setSingleChoiceItems(choices,selected,(d,i) -> staged.pick(i))
                .setPositiveButton(DialogConfirm.DONE,(d,button) -> {
            int i = staged.apply();
            Runnable apply = () -> {
                SharedPreferences.Editor p = Access.prefs(a).edit();
                p.remove("hide/"+key).remove("lock/"+key);
                if (i==1) p.putBoolean("lock/"+key,true);
                if (i==2) p.putBoolean("hide/"+key,true);
                if (key.startsWith("title/") || key.startsWith("group/") || key.startsWith("groupname/") || key.startsWith("list/")) {
                    if (i==0) p.remove("name/"+key); else p.putString("name/"+key,row[1]);
                }
                // #55: bump the persisted version itself. The combined Access.version mixes in the
                // RAM grant revision (shifted into the high bits), so persisting combined+1 made
                // the stored value explode — and eventually wrap — with every restriction edit.
                p.putLong("version",Access.persistedVersion(a)+1).commit();
                Access.forget(); back.run();
            };
            if (i==1 && !Access.hasPin(a)) Access.setPin(a,apply); else apply.run();
        }).setNegativeButton("Back",(d,i) -> { staged.discard(); back.run(); }).setOnCancelListener(d -> { staged.discard(); back.run(); }).show();
    }
}
