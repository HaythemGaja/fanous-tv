package com.nareshjagriya.tvtown;

import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.Map;
import org.junit.Test;
import static org.junit.Assert.*;

public class SettingsCatalogTest {
    @Test public void navigationArrowsOnlyOnRealDestinations() {
        assertTrue(Arrays.asList(SettingsCatalog.MORE).contains(SettingsCatalog.PLAYBACK));
        assertTrue(Arrays.asList(SettingsCatalog.MORE).contains("metadata"));
        assertFalse(Arrays.asList(SettingsCatalog.MORE).contains("receive"));   // LocalSend removed with phone sync (.30, #60)
        assertTrue(Arrays.asList(SettingsCatalog.MORE).contains("voicelang"));
        assertTrue(Arrays.asList(SettingsCatalog.MORE).contains("access"));
        assertTrue(Arrays.asList(SettingsCatalog.MORE).contains("topsource"));
        assertTrue(Arrays.asList(SettingsCatalog.MORE).contains("topleft"));
        assertTrue(Arrays.asList(SettingsCatalog.MORE).contains("topright"));
        assertTrue(Arrays.asList(SettingsCatalog.MORE).contains("iconpack"));
        assertTrue(Arrays.asList(SettingsCatalog.MORE).contains("applang"));
        assertFalse(Arrays.asList(SettingsCatalog.MORE).contains("appearance"));
        assertFalse(Arrays.asList(SettingsCatalog.MORE).contains(SettingsCatalog.PAUSE));
        assertFalse(Arrays.asList(SettingsCatalog.MORE).contains(SettingsCatalog.KIDS));
        assertFalse(Arrays.asList(SettingsCatalog.MORE).contains(SettingsCatalog.REMINDERS));
        assertFalse(Arrays.asList(SettingsCatalog.MORE).contains("restore"));
        assertFalse(Arrays.asList(SettingsCatalog.MORE).contains("savephone"));
    }
    @Test public void settingRestrictionsUseStableKeysAndExcludeAccessAndNotes() {
        Map<String,String> m = new LinkedHashMap<>();
        SettingsCatalog.remember(m,"access","Parental controls",true);
        SettingsCatalog.remember(m,"note","Explanation",false);
        SettingsCatalog.remember(m,SettingsCatalog.PLAYBACK,"Playback defaults",true);
        SettingsCatalog.remember(m,SettingsCatalog.PAUSE,"Pause live TV",true);
        SettingsCatalog.remember(m,SettingsCatalog.KIDS,"Guest mode",true);
        SettingsCatalog.remember(m,SettingsCatalog.REMINDERS,"Reminders",true);
        assertEquals(4,m.size());
        assertEquals("Playback defaults",m.get("playback_defaults"));
        assertFalse(m.containsKey("access"));
        assertFalse(m.containsKey("note"));
    }
}
