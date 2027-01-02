package com.lenomusic.android

import com.lenomusic.android.data.AppStyle
import com.lenomusic.android.ui.screens.SettingSection
import com.lenomusic.android.ui.screens.SettingsPage
import com.lenomusic.engine.model.SourceId
import org.junit.Assert.*
import org.junit.Test

class SettingsCatalogTest {
    @Test fun everyPageAndSectionCanBeFound() {
        for (page in SettingsPage.entries - SettingsPage.HOME) {
            assertTrue(page.title, SettingSection.search(page.title).any { it.page == page })
        }
        SettingSection.entries.forEach { assertTrue(it.title, it in SettingSection.search(it.title)) }
        AppStyle.entries.forEach { assertTrue(it.label, SettingSection.STYLE in SettingSection.search(it.label)) }
        SourceId.searchable.forEach { assertTrue(it.displayName, SettingSection.SEARCH in SettingSection.search(it.displayName)) }
    }

    @Test fun matchSpecificSettingsAndSeparateSimilarOnes() {
        assertEquals(listOf(SettingSection.CACHE), SettingSection.search(" 缓 存 "))
        assertEquals(listOf(SettingSection.ASSISTANT), SettingSection.search("music assistant"))
        assertEquals(listOf(SettingSection.SOUND), SettingSection.search("dSp"))
        assertTrue(SettingSection.USB in SettingSection.search("usb"))
        assertTrue(SettingSection.SOUND in SettingSection.search("USB"))
        assertEquals(setOf(SettingSection.SEARCH, SettingSection.DOWNLOAD), SettingSection.search("去重").toSet())
        assertTrue(SettingSection.search("  ").isEmpty())
        assertTrue(SettingSection.search("不存在的设置").isEmpty())
    }
}
