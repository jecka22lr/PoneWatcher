package com.jecka22lr.PoneWatcher

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.view.KeyEvent
import android.widget.ArrayAdapter
import android.widget.ListView
import android.widget.Toast
import org.jsoup.Jsoup
import kotlin.concurrent.thread

data class MenuEntry(
    val title: String,
    val target: String,
    val kind: Kind = Kind.PAGE
) {
    enum class Kind { PAGE, EPISODE, PDF, SETTINGS, PREF }
}

class MainActivity : Activity() {
    private lateinit var listView: ListView
    private val backStack = ArrayDeque<List<MenuEntry>>()
    private var currentList = listOf<MenuEntry>()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        listView = ListView(this).apply {
            isFocusable = true
            isFocusableInTouchMode = false
            requestFocus()
        }
        setContentView(listView)

        listView.setOnItemClickListener { _, _, position, _ ->
            if (position in currentList.indices) {
                onEntrySelected(currentList[position])
            }
        }

        showRootMenu()
    }

    private fun showRootMenu() {
        val entries = listOf(
            MenuEntry("1. Gen 4 (FiM / EqG / Pony Life)", "GEN4_MENU"),
            MenuEntry("2. Gen 5 (MYM / TYT / Comics)", "GEN5_MENU"),
            MenuEntry("3. Retro MLP (G1 - G3)", "RETRO_MENU"),
            MenuEntry("4. Extras (Songs / Bonus / Mashup / Fandom)", "EXTRAS_MENU"),
            MenuEntry("5. Comics (All Sections)", "COMICS_MENU"),
            MenuEntry("6. Cartoons (LPS / Owl House / Star)", "CARTOONS_MENU"),
            MenuEntry(
                "7. Settings [${Prefs.getLang(this)} | ${Prefs.getRes(this)} | Subs:${Prefs.getSubs(this)}]",
                "SETTINGS",
                MenuEntry.Kind.SETTINGS
            )
        )
        setList(entries, pushHistory = false)
    }

    private fun showSubMenu(menuKey: String) {
        val entries = when (menuKey) {
            "GEN4_MENU" -> listOf(
                MenuEntry("FiM Season 1", "https://mlp-france.com/episodes/saison1.php"),
                MenuEntry("FiM Season 2", "https://mlp-france.com/episodes/saison2.php"),
                MenuEntry("FiM Season 3", "https://mlp-france.com/episodes/saison3.php"),
                MenuEntry("FiM Season 4", "https://mlp-france.com/episodes/saison4.php"),
                MenuEntry("FiM Season 5", "https://mlp-france.com/episodes/saison5.php"),
                MenuEntry("FiM Season 6", "https://mlp-france.com/episodes/saison6.php"),
                MenuEntry("FiM Season 7", "https://mlp-france.com/episodes/saison7.php"),
                MenuEntry("FiM Season 8", "https://mlp-france.com/episodes/saison8.php"),
                MenuEntry("FiM Season 9", "https://mlp-france.com/episodes/saison9.php"),
                MenuEntry("FiM Specials", "https://mlp-france.com/episodes/specials.php"),
                MenuEntry("MLP Movie (2017)", "https://mlp-france.com/films/mlp2017.php"),
                MenuEntry("Equestria Girls", "https://mlp-france.com/films/eqg.php"),
                MenuEntry("Rainbow Rocks", "https://mlp-france.com/films/rbr.php"),
                MenuEntry("Friendship Games", "https://mlp-france.com/films/fsg.php"),
                MenuEntry("Legend of Everfree", "https://mlp-france.com/films/loe.php"),
                MenuEntry("EG Specials", "https://mlp-france.com/episodes/egs.php"),
                MenuEntry("EG Season 1", "https://mlp-france.com/episodes/egms.php"),
                MenuEntry("EG Season 2", "https://mlp-france.com/episodes/egms2.php"),
                MenuEntry("Pony Life", "https://mlp-france.com/episodes/ponylife.php")
            )
            "GEN5_MENU" -> listOf(
                MenuEntry("MLP New Generation", "https://mlp-france.com/mlpg5/mlpnewgen.php"),
                MenuEntry("Make Your Mark", "https://mlp-france.com/mlpg5/mym.php"),
                MenuEntry("Tell Your Tale S1", "https://mlp-france.com/mlpg5/tlts1.php"),
                MenuEntry("Tell Your Tale S2", "https://mlp-france.com/mlpg5/tlts2.php"),
                MenuEntry("Tell Your Tale S3", "https://mlp-france.com/mlpg5/tlts3.php"),
                MenuEntry("G5 Songs", "https://mlp-france.com/mlpg5/chansons.php"),
                MenuEntry("G5 Comics", "https://mlp-france.com/mlpg5/comics.php")
            )
            "RETRO_MENU" -> listOf(
                MenuEntry("G1 (1983)", "https://mlp-france.com/retro/g1.php"),
                MenuEntry("G2 (MLP Tales)", "https://mlp-france.com/retro/g2.php"),
                MenuEntry("G3", "https://mlp-france.com/retro/g3.php")
            )
            "EXTRAS_MENU" -> listOf(
                MenuEntry("Songs", "https://mlp-france.com/extras/chansons.php"),
                MenuEntry("Official Bonus", "https://mlp-france.com/extras/bonus.php"),
                MenuEntry("Movie Mashups", "https://mlp-france.com/extras/mashup.php"),
                MenuEntry("Fandom Videos", "https://mlp-france.com/extras/fandom.php")
            )
            "COMICS_MENU" -> listOf(
                MenuEntry("Main Series", "https://mlp-france.com/comics/issues.php"),
                MenuEntry("Annuals & Specials", "https://mlp-france.com/comics/annual.php"),
                MenuEntry("Micro-Series", "https://mlp-france.com/comics/microseries.php"),
                MenuEntry("Friends Forever", "https://mlp-france.com/comics/friends.php"),
                MenuEntry("Legends of Magic", "https://mlp-france.com/comics/lomagic.php"),
                MenuEntry("Short Series", "https://mlp-france.com/comics/shorts.php"),
                MenuEntry("Misc", "https://mlp-france.com/comics/divers.php"),
                MenuEntry("Books", "https://mlp-france.com/comics/livres.php")
            )
            "CARTOONS_MENU" -> listOf(
                MenuEntry("Littlest Pet Shop", "https://mlp-france.com/lps/index.php"),
                MenuEntry("The Owl House", "https://mlp-france.com/luz/index.php"),
                MenuEntry("Star vs. Forces of Evil", "https://mlp-france.com/star/index.php")
            )
            else -> emptyList()
        }
        setList(entries, pushHistory = true)
    }

    private fun showSettingsMenu() {
        val entries = listOf(
            MenuEntry("Audio: VO (English) [Default]", "${Prefs.KEY_LANG}:VO", MenuEntry.Kind.PREF),
            MenuEntry("Audio: VF (French)", "${Prefs.KEY_LANG}:VF", MenuEntry.Kind.PREF),
            MenuEntry("Resolution: 480p [Default]", "${Prefs.KEY_RES}:480p", MenuEntry.Kind.PREF),
            MenuEntry("Resolution: 720p", "${Prefs.KEY_RES}:720p", MenuEntry.Kind.PREF),
            MenuEntry("Resolution: 360p", "${Prefs.KEY_RES}:360p", MenuEntry.Kind.PREF),
            MenuEntry("Captions: English (en) [Default]", "${Prefs.KEY_SUBS}:en", MenuEntry.Kind.PREF),
            MenuEntry("Captions: French (fr)", "${Prefs.KEY_SUBS}:fr", MenuEntry.Kind.PREF),
            MenuEntry("Captions: Off", "${Prefs.KEY_SUBS}:none", MenuEntry.Kind.PREF)
        )
        setList(entries, pushHistory = true)
    }

    private fun setList(items: List<MenuEntry>, pushHistory: Boolean) {
        if (pushHistory && currentList.isNotEmpty()) {
            backStack.addLast(currentList)
        }
        currentList = items
        listView.adapter = ArrayAdapter(this, android.R.layout.simple_list_item_1, items.map { it.title })
        listView.setSelection(0)
    }

    private fun onEntrySelected(entry: MenuEntry) {
        when (entry.kind) {
            MenuEntry.Kind.SETTINGS -> showSettingsMenu()
            MenuEntry.Kind.PREF -> {
                val parts = entry.target.split(":")
                if (parts.size == 2) {
                    Prefs.setPref(this, parts[0], parts[1])
                    Toast.makeText(this, "Saved ${parts[0]} = ${parts[1]}", Toast.LENGTH_SHORT).show()
                    backStack.clear()
                    showRootMenu()
                }
            }
            MenuEntry.Kind.EPISODE -> {
                startActivity(Intent(this, PlayerActivity::class.java).apply {
                    putExtra("PAGE_URL", entry.target)
                })
            }
            MenuEntry.Kind.PDF -> {
                startActivity(Intent(this, ComicReaderActivity::class.java).apply {
                    putExtra("COMIC_URL", entry.target)
                })
            }
            MenuEntry.Kind.PAGE -> {
                if (entry.target.endsWith("_MENU")) {
                    showSubMenu(entry.target)
                } else {
                    crawlPageLinks(entry.target)
                }
            }
        }
    }

    private fun crawlPageLinks(url: String) {
        Toast.makeText(this, "Loading...", Toast.LENGTH_SHORT).show()
        val preferVo = Prefs.getLang(this).equals("VO", ignoreCase = true)

        thread {
            try {
                val doc = Jsoup.connect(url)
                    .userAgent("Mozilla/5.0")
                    .timeout(10_000)
                    .get()

                // Remove top navigation bar and footer
                doc.select(".barre, .copyrights").remove()

                // 1. Parse episode cards (<li class="list3"> inside <ul class="flex">)
                val cardItems = doc.select("ul.flex li.list3, li.list3")
                    .mapNotNull { card ->
                        val links = card.select("a[href]").mapNotNull { a ->
                            val abs = a.absUrl("href")
                            if (abs.isBlank()) null else abs
                        }
                        if (links.isEmpty()) return@mapNotNull null

                        val preferredLink = if (preferVo) {
                            links.firstOrNull { it.contains("vo.php", ignoreCase = true) }
                        } else {
                            links.firstOrNull { it.contains("vf.php", ignoreCase = true) }
                        } ?: links.first()

                        val epLabel = card.selectFirst("b")?.text()?.trim().orEmpty()
                        val fullTextLines = card.text()
                            .replace("VOSTFR", "")
                            .replace("VF", "")
                            .trim()
                        val titleText = if (epLabel.isNotEmpty() && fullTextLines.startsWith(epLabel)) {
                            val rest = fullTextLines.removePrefix(epLabel).trim()
                            if (rest.isNotEmpty()) "$epLabel - $rest" else epLabel
                        } else {
                            fullTextLines.ifEmpty { preferredLink.substringAfterLast('/') }
                        }

                        MenuEntry(titleText, preferredLink, MenuEntry.Kind.EPISODE)
                    }
                    .distinctBy { it.target }

                if (cardItems.isNotEmpty()) {
                    runOnUiThread { setList(cardItems, pushHistory = true) }
                    return@thread
                }

                // 2. Fallback for non-card pages (comics, specials, sub-menus)
                val bodyRoot = doc.selectFirst(".page") ?: doc.body()
                val fallbackItems = bodyRoot.select("a[href]")
                    .mapNotNull { anchor ->
                        val abs = anchor.absUrl("href")
                        val label = anchor.text().trim().ifEmpty {
                            anchor.selectFirst("img[alt]")?.attr("alt")?.trim().orEmpty()
                        }.ifEmpty {
                            abs.substringAfterLast('/').ifEmpty { abs }
                        }

                        if (abs.isBlank() ||
                            abs == url ||
                            abs.contains("amazon.", ignoreCase = true) ||
                            abs.contains("priceminister.", ignoreCase = true) ||
                            abs.contains("fnac.", ignoreCase = true) ||
                            abs.contains("accueil.php", ignoreCase = true)
                        ) {
                            return@mapNotNull null
                        }

                        when {
                            abs.endsWith(".pdf", ignoreCase = true) ->
                                MenuEntry(label, abs, MenuEntry.Kind.PDF)
                            abs.contains("vo.php", ignoreCase = true) ||
                                abs.contains("vf.php", ignoreCase = true) ||
                                abs.endsWith(".mp4", ignoreCase = true) ->
                                MenuEntry(label, abs, MenuEntry.Kind.EPISODE)
                            abs.contains("mlp-france.com", ignoreCase = true) ->
                                MenuEntry(label, abs, MenuEntry.Kind.PAGE)
                            else -> null
                        }
                    }
                    .distinctBy { it.target }

                runOnUiThread {
                    if (fallbackItems.isEmpty()) {
                        Toast.makeText(this, "No items found on page", Toast.LENGTH_SHORT).show()
                    } else {
                        setList(fallbackItems, pushHistory = true)
                    }
                }
            } catch (e: Exception) {
                runOnUiThread {
                    Toast.makeText(this, "Network error: ${e.message}", Toast.LENGTH_LONG).show()
                }
            }
        }
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent?): Boolean {
        if (keyCode in KeyEvent.KEYCODE_1..KeyEvent.KEYCODE_9) {
            val idx = keyCode - KeyEvent.KEYCODE_1
            if (idx in currentList.indices) {
                listView.setSelection(idx)
                onEntrySelected(currentList[idx])
                return true
            }
        }
        return super.onKeyDown(keyCode, event)
    }

    @Deprecated("Deprecated in Android 13+; valid for API 30")
    override fun onBackPressed() {
        if (backStack.isNotEmpty()) {
            currentList = backStack.removeLast()
            listView.adapter = ArrayAdapter(
                this,
                android.R.layout.simple_list_item_1,
                currentList.map { it.title }
            )
            listView.setSelection(0)
        } else {
            @Suppress("DEPRECATION")
            super.onBackPressed()
        }
    }
}
