package com.kabigonis.sorairo

import android.content.Context
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

/** A theme listed on themes.omarchy.org. */
class CatalogTheme(
    val title: String,
    val owner: String,
    val repo: String,
    /** Its screenshot on the marketplace CDN. */
    val imageUrl: String,
    val slug: String = "",
    val author: String = "",
    val description: String = "",
    val license: String = "",
    val mode: String = "",
    val hue: String = "",
    val tags: List<String> = emptyList(),
    val stars: Int = 0,
    val addedAt: String = "",
    val featured: Boolean = false,
    /** Hex colors, accent first. */
    val palette: List<String> = emptyList(),
    val wallpapers: Int = 0,
    val wallpaperBytes: Long = 0,
    val hasVideo: Boolean = false
) {
    /** "owner/repo", lowercase, for comparing. */
    val key: String get() = "$owner/$repo".lowercase()

    /** "owner/repo", as shown to the user. */
    val label: String get() = "$owner/$repo"

    /** Folder name of the installed copy. */
    val id: String get() = CommunityThemes.idFor(owner, repo)
}

/**
 * Community Omarchy themes: the list on themes.omarchy.org and one-tap installs
 * from each theme's GitHub repo.
 *
 * Only the palette is fetched (colors.toml, or alacritty.toml for older themes),
 * a few kilobytes, never the whole repo. Nothing from a theme is ever run; the
 * text is parsed for hex colors and the rest is ignored.
 *
 * The list is the marketplace's JSON catalog, so a redesign of the website doesn't affect it.
 * The alacritty.toml fallback for older themes follows Omalauncher, MIT, Copyright (c) 2026 Simon Schubert
 * and contributors. See THIRD_PARTY.md. Themes and screenshots belong to their
 * authors; screenshots are cached on the device for browsing, never bundled.
 */
object CommunityThemes {
    private const val CDN = "https://cdn.themes.omarchy.org"
    const val CATALOG = "$CDN/v1/catalog.json"
    private const val USER_AGENT = "Sorairo (Android launcher)"
    private const val CATALOG_FRESH_MS = 6L * 60L * 60L * 1000L
    private const val MAX_CATALOG_BYTES = 32 * 1024 * 1024
    private const val MAX_IMAGE_BYTES = 3 * 1024 * 1024
    private const val MAX_THEME_FILE_BYTES = 256 * 1024

    private val PART = Regex("^[A-Za-z0-9_.-]+$")
    private val SAFE_FILE = Regex("^[A-Za-z0-9_-][A-Za-z0-9._-]*$")
    private val SAFE_ID = Regex("^[a-z0-9][a-z0-9._-]*$")

    private val HEX = Regex("^#[0-9a-fA-F]{6}$")
    private val PALETTE_KEYS = listOf("accent", "background", "foreground", "red", "yellow", "green", "cyan", "blue", "magenta")

    /** The curators' collections from the last saved catalog. */
    fun cachedCollections(context: Context, today: String): List<ThemeCollection> =
        runCatching { parseCollections(catalogFile(context).readText(), today) }.getOrDefault(emptyList())

    // ---------------------------------------------------------------- catalog

    private fun catalogFile(context: Context) = File(context.cacheDir, "theme-catalog-full.json")
    private fun imageDir(context: Context) = File(context.cacheDir, "theme-catalog")

    /** The last list that parsed, or empty. Safe to call off the main thread. */
    fun cachedCatalog(context: Context): List<CatalogTheme> =
        runCatching { parseCatalog(catalogFile(context).readText()) }.getOrDefault(emptyList())

    fun catalogIsFresh(context: Context): Boolean {
        val f = catalogFile(context)
        return f.isFile && System.currentTimeMillis() - f.lastModified() < CATALOG_FRESH_MS
    }

    /**
     * Downloads and parses the catalog. With [reuseSaved], sends the saved copy's ETag and returns
     * null when the server says nothing changed, which skips the download. Blocking.
     */
    fun fetchCatalog(context: Context, reuseSaved: Boolean = false): List<CatalogTheme>? {
        val file = catalogFile(context)
        val tagFile = File(file.path + ".etag")
        val c = URL(CATALOG).openConnection() as HttpURLConnection
        c.connectTimeout = 10_000
        c.readTimeout = 20_000
        c.setRequestProperty("User-Agent", USER_AGENT)
        if (reuseSaved && file.isFile && tagFile.isFile) c.setRequestProperty("If-None-Match", tagFile.readText())
        try {
            val code = c.responseCode
            if (code == 304) {
                file.setLastModified(System.currentTimeMillis())
                return null
            }
            if (code != 200) throw IOException("HTTP $code")
            val out = ByteArrayOutputStream()
            c.inputStream.use { input ->
                val buf = ByteArray(32 * 1024)
                while (true) {
                    val n = input.read(buf)
                    if (n < 0) break
                    if (out.size() + n > MAX_CATALOG_BYTES) throw IOException("file too large")
                    out.write(buf, 0, n)
                }
            }
            val bytes = out.toByteArray()
            val parsed = parseCatalog(String(bytes, Charsets.UTF_8))
            // An unreadable or empty catalog keeps the old copy.
            if (parsed.isEmpty()) throw IOException("theme catalog format not recognised")
            writeAtomically(file, bytes)
            c.getHeaderField("ETag")?.let { tagFile.writeText(it) } ?: tagFile.delete()
            return parsed
        } finally {
            c.disconnect()
        }
    }

    /** One bad entry is skipped, never the whole list. */
    internal fun parseCatalog(json: String): List<CatalogTheme> {
        val themes = runCatching { JSONObject(json).getJSONArray("themes") }.getOrNull() ?: return emptyList()
        return (0 until themes.length()).mapNotNull { i ->
            val item = themes.optJSONObject(i) ?: return@mapNotNull null
            val (owner, repo) = parseRepoUrl(item.optString("repo")) ?: return@mapNotNull null
            val title = item.optString("name").trim().ifEmpty { item.optString("slug").ifEmpty { repo } }
            val thumb = item.optJSONObject("preview")?.optString("thumb").orEmpty().ifEmpty { item.optString("thumb") }.ifEmpty {
                val slug = item.optString("slug")
                val commit = item.optString("commit")
                if (slug.isEmpty() || commit.isEmpty()) "" else "$CDN/v1/previews/$slug/$commit/480.webp"
            }
            // A theme without a usable screenshot is still listed.
            val colors = item.optJSONObject("colors")
            val backgrounds = item.optJSONObject("backgrounds")
            val tags = item.optJSONArray("tags")
            fun text(key: String) = if (item.isNull(key)) "" else item.optString(key)
            CatalogTheme(
                title, owner, repo, thumb.takeIf { it.startsWith("$CDN/") }.orEmpty(),
                slug = text("slug"),
                author = item.optJSONObject("author")?.optString("login") ?: text("author"),
                description = text("description"),
                license = text("license"),
                mode = text("mode"),
                hue = text("hue"),
                tags = (0 until (tags?.length() ?: 0)).map { tags!!.optString(it) },
                stars = item.optInt("stars"),
                addedAt = text("added_at"),
                featured = item.optBoolean("featured"),
                palette = PALETTE_KEYS.mapNotNull { colors?.optString(it)?.takeIf(HEX::matches) },
                wallpapers = backgrounds?.optInt("count") ?: 0,
                wallpaperBytes = backgrounds?.optLong("total_bytes") ?: 0L,
                hasVideo = backgrounds?.optBoolean("has_video") == true
            )
        }.distinctBy { it.key }
    }

    /** "https://github.com/owner/repo[.git][/]" -> owner to repo, else null. */
    internal fun parseRepoUrl(input: String): Pair<String, String>? {
        val path = input.trim().removePrefix("https://").removePrefix("http://")
            .removePrefix("www.").takeIf { it.startsWith("github.com/") }
            ?.removePrefix("github.com/") ?: return null
        val parts = path.trimEnd('/').removeSuffix(".git").split('/')
        if (parts.size != 2 || parts.any { !PART.matches(it) || it.startsWith('.') }) return null
        return parts[0] to parts[1]
    }

    /** The theme's screenshot, downloaded once. Blocking. Null when it can't be had. */
    fun imageFile(context: Context, theme: CatalogTheme): File? = runCatching {
        // Every preview is called 480.webp, so the whole path names the cached copy.
        val name = theme.imageUrl.removePrefix("$CDN/").replace(Regex("[^A-Za-z0-9._-]"), "-")
        check(SAFE_FILE.matches(name)) { "odd image name" }
        check(theme.imageUrl.startsWith("$CDN/")) { "image not on the theme CDN" }
        val file = File(imageDir(context), name)
        if (!file.isFile) {
            val bytes = httpGet(theme.imageUrl, MAX_IMAGE_BYTES) ?: error("no image")
            writeAtomically(file, bytes)
        }
        file
    }.getOrNull()

    private const val MAX_CACHE_BYTES = 30L * 1024 * 1024

    /** Keeps saved screenshots under the limit, dropping the oldest, and removes catalogs older builds saved. */
    fun trimCache(context: Context) {
        listOf("theme-catalog.html", "theme-catalog.json").forEach {
            File(catalogFile(context).parentFile, it).delete()
        }
        var total = 0L
        imageDir(context).listFiles()?.sortedByDescending { it.lastModified() }?.forEach {
            total += it.length()
            if (total > MAX_CACHE_BYTES) it.delete()
        }
    }

    // ---------------------------------------------------------------- install

    internal fun idFor(owner: String, repo: String): String =
        "${owner}_$repo".lowercase().replace(Regex("[^a-z0-9._-]"), "-")

    private fun root(context: Context) = File(context.filesDir, "community-themes")

    fun installedIds(context: Context): Set<String> =
        root(context).listFiles()?.filter { File(it, "colors.toml").isFile }?.map { it.name }?.toSet()
            ?: emptySet()

    /**
     * Installed themes with original catalog metadata when available. The
     * fallback keeps offline or no-longer-listed installs visible as well.
     */
    fun installedCatalog(context: Context, catalog: List<CatalogTheme>): List<CatalogTheme> {
        val byId = catalog.associateBy { it.id }
        return (root(context).listFiles() ?: emptyArray())
            .filter { File(it, "colors.toml").isFile }
            .sortedBy { File(it, "colors.toml").lastModified() }
            .mapNotNull { dir ->
                byId[dir.name] ?: runCatching {
                    val repo = File(dir, "repo.txt").takeIf { it.isFile }?.readText()?.trim()
                        ?: return@runCatching null
                    val parts = repo.split("/")
                    if (parts.size != 2 || parts.any { !PART.matches(it) }) return@runCatching null
                    val title = File(dir, "title.txt").takeIf { it.isFile }?.readText()?.trim()
                        ?.takeIf { it.isNotEmpty() } ?: OmarchyThemes.titleOf(dir.name)
                    CatalogTheme(title, parts[0], parts[1], "")
                }.getOrNull()
            }
    }

    /**
     * Palette suggestions: [theme]'s palette text WITHOUT installing it (nothing is stored here). One request per
     * file, at HEAD only (install also retries main and master; a scan doesn't, to halve the requests; a theme that
     * only resolves through those branches just isn't suggested). Same files and same checks as install: colors.toml
     * first, then alacritty.toml converted the same way, and the text must parse as a palette. Never throws.
     */
    internal fun fetchPaletteText(theme: CatalogTheme): PaletteFetch {
        return try {
            val base = "https://raw.githubusercontent.com/${theme.owner}/${theme.repo}/HEAD/"
            val colors = httpGet(base + "colors.toml", MAX_THEME_FILE_BYTES)
            if (colors != null) {
                val text = String(colors, Charsets.UTF_8)
                if (OmarchyThemes.fromColorsToml(theme.id, text) != null) return PaletteFetch.Found(text)
            }
            val alacritty = httpGet(base + "alacritty.toml", MAX_THEME_FILE_BYTES)
            if (alacritty != null) {
                val map = fromAlacritty(String(alacritty, Charsets.UTF_8))
                if (map != null) {
                    val converted = map.entries.joinToString("\n") { "${it.key} = \"${it.value}\"" }
                    if (OmarchyThemes.fromColorsToml(theme.id, converted) != null) return PaletteFetch.Found(converted)
                }
            }
            PaletteFetch.NoPalette
        } catch (e: java.io.IOException) {
            classifyFetchError(e.message)
        } catch (e: Exception) {
            PaletteFetch.Failed(e.message ?: "error")
        }
    }

    /**
     * The theme's palette, downloading it first when it isn't installed yet.
     * Blocking: call from a background thread. Throws with a readable message.
     */
    fun install(context: Context, theme: CatalogTheme): OmarchyThemes.Palette {
        val dir = File(root(context), theme.id)
        val have = File(dir, "colors.toml")
        if (have.isFile) {
            readInstalled(dir)?.let { return it }
        }

        var toml: String? = null
        var palette: OmarchyThemes.Palette? = null

        rawFile(theme, "colors.toml")?.let { text ->
            OmarchyThemes.fromColorsToml(theme.id, text)?.let { toml = text; palette = it }
        }
        if (palette == null) {
            rawFile(theme, "alacritty.toml")?.let { text ->
                fromAlacritty(text)?.let { map ->
                    val converted = map.entries.joinToString("\n") { "${it.key} = \"${it.value}\"" }
                    OmarchyThemes.fromColorsToml(theme.id, converted)?.let { toml = converted; palette = it }
                }
            }
        }
        val found = palette ?: throw IOException("no usable colors in ${theme.label}")

        dir.mkdirs()
        File(dir, "title.txt").writeText(theme.title)
        File(dir, "repo.txt").writeText(theme.label)
        // colors.toml last: its presence marks a complete install.
        writeAtomically(have, toml!!.toByteArray(Charsets.UTF_8))
        return named(found, theme.title)
    }

    /** Installed themes, oldest first. Quick: reads a few small files. */
    fun loadInstalled(context: Context): List<OmarchyThemes.Palette> =
        (root(context).listFiles() ?: emptyArray())
            .filter { File(it, "colors.toml").isFile }
            .sortedBy { File(it, "colors.toml").lastModified() }
            .mapNotNull { readInstalled(it) }

    fun remove(context: Context, id: String) {
        if (!SAFE_ID.matches(id)) return
        File(root(context), id).deleteRecursively()
    }

    private fun readInstalled(dir: File): OmarchyThemes.Palette? = runCatching {
        val toml = File(dir, "colors.toml").readText()
        val title = File(dir, "title.txt").takeIf { it.isFile }?.readText()?.trim()
            ?.takeIf { it.isNotEmpty() } ?: OmarchyThemes.titleOf(dir.name)
        OmarchyThemes.fromColorsToml(dir.name, toml)?.let { named(it, title) }
    }.getOrNull()

    private fun named(p: OmarchyThemes.Palette, name: String) = OmarchyThemes.Palette(
        p.id, name, p.bg, p.fg, p.dim, p.blue, p.green, p.accent, p.sel, p.isLight, p.ansiColors
    )

    // ------------------------------------------------- older themes: alacritty

    private val SECTION = Regex("""^\s*\[([^\]]*)]\s*$""")
    private val HEX_VALUE = Regex(
        """^(?:["'](?:0[xX]|#)?([0-9a-fA-F]{6})["'](?:\s*#.*)?|(?:0[xX])?([0-9a-fA-F]{6})(?:\s*#.*)?)$"""
    )

    /**
     * The colors of an alacritty.toml as colors.toml-style keys (accent, selection,
     * background, foreground, color0..color15), or null when it lacks the eight
     * normal colors. Mirrors how Omarchy reads such themes.
     */
    internal fun fromAlacritty(text: String): Map<String, String>? {
        val direct = HashMap<String, String>()
        val dotted = HashMap<String, String>()
        var section = ""
        for (line in text.lineSequence()) {
            if (line.trimStart().startsWith("[")) {
                section = SECTION.find(line)?.groupValues?.get(1)?.trim() ?: ""
                continue
            }
            if (section.isEmpty()) continue
            val eq = line.indexOf('=').takeIf { it > 0 } ?: continue
            val key = line.substring(0, eq).trim()
            if (key.isEmpty() || key.startsWith("#")) continue
            val m = HEX_VALUE.find(line.substring(eq + 1).trim()) ?: continue
            val hex = "#" + m.groupValues[1].ifEmpty { m.groupValues[2] }.lowercase()
            val target = if (section == "colors" && '.' in key) dotted else direct
            val full = "$section.$key"
            if (!target.containsKey(full)) target[full] = hex
        }
        val all = dotted + direct
        val names = listOf("black", "red", "green", "yellow", "blue", "magenta", "cyan", "white")
        val normal = names.map { all["colors.normal.$it"] ?: return null }
        val bright = names.mapIndexed { i, n -> all["colors.bright.$n"] ?: normal[i] }
        val background = all["colors.primary.background"] ?: normal[0]
        val foreground = all["colors.primary.foreground"] ?: normal[7]
        val out = linkedMapOf(
            "accent" to normal[4],
            "background" to background,
            "foreground" to foreground
        )
        all["colors.selection.background"]?.let { out["selection"] = it }
        val colors = listOf(background) + normal.subList(1, 7) + foreground + bright
        colors.forEachIndexed { i, c -> out["color$i"] = c }
        return out
    }

    // ----------------------------------------------------------------- network

    /** A file from the theme's repo, trying its default branch first. Null when it isn't there. */
    private fun rawFile(theme: CatalogTheme, path: String): String? {
        for (ref in listOf("HEAD", "main", "master")) {
            val url = "https://raw.githubusercontent.com/${theme.owner}/${theme.repo}/$ref/$path"
            val bytes = httpGet(url, MAX_THEME_FILE_BYTES)
            if (bytes != null) return String(bytes, Charsets.UTF_8)
        }
        return null
    }

    /** Null on 404; throws on other failures. HTTPS only, size-capped. */
    private fun httpGet(url: String, maxBytes: Int): ByteArray? {
        require(url.startsWith("https://")) { "https only" }
        val c = URL(url).openConnection() as HttpURLConnection
        c.connectTimeout = 10_000
        c.readTimeout = 20_000
        c.setRequestProperty("User-Agent", USER_AGENT)
        try {
            val code = c.responseCode
            if (code == 404) return null
            if (code != 200) throw IOException("HTTP $code")
            val out = ByteArrayOutputStream()
            c.inputStream.use { input ->
                val buf = ByteArray(8192)
                var total = 0
                while (true) {
                    val n = input.read(buf)
                    if (n < 0) break
                    total += n
                    if (total > maxBytes) throw IOException("file too large")
                    out.write(buf, 0, n)
                }
            }
            return out.toByteArray()
        } finally {
            c.disconnect()
        }
    }


    data class GithubWallpaperFile(
        val name: String,
        val size: Long,
        val downloadUrl: String,
        val htmlUrl: String
    )

    /** Lists one exact GitHub directory. Null/empty means the folder is absent or empty. */
    fun fetchGithubDirectory(owner: String, repo: String, path: String): List<GithubWallpaperFile> {
        val safePart = Regex("^[A-Za-z0-9][A-Za-z0-9_.-]*$")
        require(safePart.matches(owner) && safePart.matches(repo)) { "invalid GitHub repository" }
        require(path.split('/').all { safePart.matches(it) }) { "invalid GitHub path" }
        val encodedPath = path.split('/').joinToString("/") {
            java.net.URLEncoder.encode(it, "UTF-8").replace("+", "%20")
        }
        val url = "https://api.github.com/repos/$owner/$repo/contents/$encodedPath"
        val bytes = httpGetBinary(url, 2 * 1024 * 1024) ?: return emptyList()
        val json = org.json.JSONArray(String(bytes, Charsets.UTF_8))
        val extensions = setOf("jpg", "jpeg", "png", "webp")
        return (0 until json.length()).mapNotNull { i ->
            val item = json.optJSONObject(i) ?: return@mapNotNull null
            val name = item.optString("name")
            val size = item.optLong("size", Long.MAX_VALUE)
            val download = item.optString("download_url")
            val html = item.optString("html_url")
            val ext = name.substringAfterLast('.', "").lowercase()
            if (item.optString("type") != "file" ||
                !SAFE_FILE.matches(name) || name.startsWith(".") ||
                ext !in extensions || size <= 0L || size > 15L * 1024L * 1024L ||
                !isAllowedUrl(download, setOf("raw.githubusercontent.com")) ||
                !isAllowedUrl(html, setOf("github.com"))) return@mapNotNull null
            GithubWallpaperFile(name, size, download, html)
        }
    }

    /** Stream a binary GitHub asset to disk, enforcing HTTPS, host and redirect limits. */
    fun downloadGithubBinary(url: String, destination: File, maxBytes: Long): Long {
        val connection = openGithubConnection(url, setOf("raw.githubusercontent.com"))
        try {
            val code = connection.responseCode
            if (code == 403) throw IOException("GitHub rate limit reached (HTTP 403)")
            if (code == 404) throw IOException("wallpaper not found (HTTP 404)")
            if (code != 200) throw IOException("GitHub download failed (HTTP $code)")
            val declared = connection.getHeaderFieldLong("Content-Length", -1L)
            if (declared > maxBytes) throw IOException("file too large")
            destination.parentFile?.mkdirs()
            var total = 0L
            connection.inputStream.use { input ->
                destination.outputStream().use { output ->
                    val buffer = ByteArray(16 * 1024)
                    while (true) {
                        val count = input.read(buffer)
                        if (count < 0) break
                        total += count
                        if (total > maxBytes) throw IOException("file too large")
                        output.write(buffer, 0, count)
                    }
                    output.flush()
                }
            }
            return total
        } catch (e: Exception) {
            destination.delete()
            throw e
        } finally {
            connection.disconnect()
        }
    }

    /** Small binary response for GitHub's contents API; 404 is a missing directory. */
    private fun httpGetBinary(url: String, maxBytes: Int): ByteArray? {
        val connection = openGithubConnection(url, setOf("api.github.com"))
        try {
            val code = connection.responseCode
            if (code == 404) return null
            if (code == 403) throw IOException("GitHub rate limit reached (HTTP 403)")
            if (code != 200) throw IOException("GitHub request failed (HTTP $code)")
            val declared = connection.getHeaderFieldLong("Content-Length", -1L)
            if (declared > maxBytes) throw IOException("response too large")
            val output = ByteArrayOutputStream()
            connection.inputStream.use { input ->
                val buffer = ByteArray(8192)
                var total = 0
                while (true) {
                    val count = input.read(buffer)
                    if (count < 0) break
                    total += count
                    if (total > maxBytes) throw IOException("response too large")
                    output.write(buffer, 0, count)
                }
            }
            return output.toByteArray()
        } finally {
            connection.disconnect()
        }
    }

    private fun isAllowedUrl(value: String, hosts: Set<String>): Boolean = runCatching {
        val uri = java.net.URI(value)
        uri.scheme == "https" && uri.host in hosts && uri.userInfo == null &&
            (uri.port == -1 || uri.port == 443)
    }.getOrDefault(false)

    private fun openGithubConnection(initial: String, hosts: Set<String>): HttpURLConnection {
        var current = URL(initial)
        var redirects = 0
        while (true) {
            require(current.protocol == "https" && current.host in hosts && current.userInfo == null &&
                (current.port == -1 || current.port == 443)) {
                "blocked GitHub URL"
            }
            val connection = current.openConnection() as HttpURLConnection
            connection.instanceFollowRedirects = false
            connection.connectTimeout = 10_000
            connection.readTimeout = 20_000
            connection.setRequestProperty("User-Agent", "Sorairo")
            connection.setRequestProperty("Accept", "application/vnd.github+json")
            val code = connection.responseCode
            if (code in 300..399) {
                val location = connection.getHeaderField("Location")
                connection.disconnect()
                if (location.isNullOrBlank() || redirects >= 3) throw IOException("too many or invalid GitHub redirects")
                current = URL(current, location)
                redirects++
                continue
            }
            return connection
        }
    }

    private fun writeAtomically(file: File, bytes: ByteArray) {
        file.parentFile?.mkdirs()
        val tmp = File(file.parentFile, file.name + ".tmp")
        tmp.writeBytes(bytes)
        if (!tmp.renameTo(file)) {
            file.delete()
            if (!tmp.renameTo(file)) throw IOException("couldn't save ${file.name}")
        }
    }
}
