// SPDX-License-Identifier: GPL-3.0-or-later
package app.reelseam

import android.content.Intent
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.withLink
import androidx.compose.ui.unit.dp
import app.reelseam.engine.Engine
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

const val APP_SOURCE = "https://github.com/SkyDontFall/ReelSeam"

/** [texts] are files in assets/licenses. */
private class Component(val name: String, val about: String, val source: String, vararg val texts: String)

private val components = listOf(
    Component(
        "ReelSeam",
        "Free software under the GNU General Public License, version 3 or later. It comes with no warranty. " +
            "You may share and change it under the terms of that license.",
        APP_SOURCE, "GPL-3.0",
    ),
    Component(
        "FFmpeg 9.1",
        "Reads, decodes and writes the files. Used under the GNU General Public License, version 3 or later, with " +
            "a few small changes. Those and the build script are in this app's source, under engine/ffmpeg.",
        "https://ffmpeg.org/releases/ffmpeg-9.1.tar.xz", "FFmpeg-notice", "GPL-3.0",
    ),
    Component(
        "dav1d 1.5.5", "Decodes AV1 video. BSD 2-clause license.",
        "https://downloads.videolan.org/pub/videolan/dav1d/1.5.5/dav1d-1.5.5.tar.xz", "dav1d-license",
    ),
    Component(
        "Opus 1.6.1", "Encodes Opus sound. BSD 3-clause license.",
        "https://downloads.xiph.org/releases/opus/opus-1.6.1.tar.gz", "Opus-license",
    ),
    Component(
        "libwebp 1.6.0", "Encodes WebP pictures. BSD 3-clause license, with a patent grant.",
        "https://storage.googleapis.com/downloads.webmproject.org/releases/webp/libwebp-1.6.0.tar.gz", "libwebp-license",
    ),
    Component(
        "x264", "Encodes H.264 video. Copyright © 2003–2025 x264 project. Used under the GNU General Public License, version 3 or later.",
        "https://code.videolan.org/videolan/x264/-/archive/b35605ace3ddf7c1a5d67a2eb553f034aef41d55/x264-b35605ace3ddf7c1a5d67a2eb553f034aef41d55.tar.gz", "GPL-3.0",
    ),
    Component(
        "x265 4.2", "Encodes HEVC video. Copyright © 2013–2025 MulticoreWare, Inc. Used under the GNU General Public License, version 3 or later.",
        "https://bitbucket.org/multicoreware/x265_git/downloads/x265_4.2.tar.gz", "GPL-3.0",
    ),
    Component(
        "SVT-AV1 4.3.0", "Encodes AV1 video. BSD 3-clause Clear license, with the patent license of the Alliance for Open Media.",
        "https://gitlab.com/AOMediaCodec/SVT-AV1/-/archive/v4.3.0/SVT-AV1-v4.3.0.tar.gz", "SVT-AV1-license",
    ),
    Component(
        "libvpx 1.17.0", "Encodes VP9 video. BSD 3-clause license, with a patent grant.",
        "https://github.com/webmproject/libvpx/archive/refs/tags/v1.17.0.tar.gz", "libvpx-license",
    ),
    Component(
        "LAME 4.1",
        "Encodes MP3 sound. Used under the GNU Library General Public License, version 2 or later. " +
            "Home page: https://lame.sourceforge.io",
        "https://sourceforge.net/projects/lame/files/lame/4.1/lame-4.1.tar.gz/download", "LGPL-2.0",
    ),
    Component(
        "libass 0.17.5", "Draws text and subtitles into the picture. ISC license.",
        "https://github.com/libass/libass/releases/download/0.17.5/libass-0.17.5.tar.xz", "libass-license",
    ),
    Component(
        "vid.stab 1.1.2", "Finds how the camera shakes, for the stabilizer. Copyright © 2007–2011 Georg Martius. Used under the GNU General Public License, version 3 or later.",
        "https://github.com/georgmartius/vid.stab/archive/refs/tags/v1.1.2.tar.gz", "GPL-3.0",
    ),
    Component(
        "FreeType 2.15.0",
        "Reads the font for libass. Portions of this software are copyright © 2026 The FreeType Project (https://freetype.org). " +
            "All rights reserved. Used under the FreeType License.",
        "https://download.savannah.gnu.org/releases/freetype/freetype-2.15.0.tar.xz", "FreeType-FTL",
    ),
    Component(
        "FriBidi 1.0.18", "Puts right-to-left text in order for libass. GNU Lesser General Public License, version 2.1 or later.",
        "https://github.com/fribidi/fribidi/releases/download/v1.0.18/fribidi-1.0.18.tar.xz", "LGPL-2.1",
    ),
    Component(
        "HarfBuzz 15.2.0", "Shapes text for libass. MIT license.",
        "https://github.com/harfbuzz/harfbuzz/releases/download/15.2.0/harfbuzz-15.2.0.tar.xz", "HarfBuzz-license",
    ),
    Component(
        "RNNoise's model", "What the noise remover has learned, from RNNoise 0.1 in the form that FFmpeg reads. Copyright © 2017 Mozilla and others. BSD 3-clause license.",
        "https://github.com/xiph/rnnoise", "RNNoise-license",
    ),
    Component(
        "Noto Sans", "The font of text in the picture. Copyright 2022 The Noto Project Authors. SIL Open Font License 1.1.",
        "https://github.com/notofonts/latin-greek-cyrillic", "NotoSans-OFL",
    ),
    Component(
        "Inter 4.1", "The font of this app's screens, with fewer letters. Copyright 2016 The Inter Project Authors. SIL Open Font License 1.1.",
        "https://github.com/rsms/inter", "Inter-OFL",
    ),
    Component(
        "AndroidX, Jetpack Compose and Media3", "Screen elements and playback. Apache License 2.0.",
        "https://github.com/androidx", "Apache-2.0",
    ),
    Component(
        "Kotlin and kotlinx.coroutines", "Language libraries. Apache License 2.0.",
        "https://github.com/JetBrains/kotlin", "Apache-2.0",
    ),
    Component("Guava", "Used by Media3. Apache License 2.0.", "https://github.com/google/guava", "Apache-2.0"),
    Component("JSpecify", "Used by AndroidX. Apache License 2.0.", "https://github.com/jspecify/jspecify", "Apache-2.0"),
    Component(
        "LLVM libc++", "C++ library. Apache License 2.0 with LLVM exception.",
        "https://github.com/llvm/llvm-project", "Apache-2.0", "LLVM-exception",
    ),
)

/** Licenses of everything in the app, and where its source code is. */
@Composable
fun AboutScreen(model: EditorViewModel, onClose: () -> Unit) {
    var shown by rememberSaveable { mutableStateOf<String?>(null) }
    BackHandler { if (shown != null) shown = null else onClose() }
    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Column(Modifier.safeDrawingPadding()) {
            TextButton({ if (shown != null) shown = null else onClose() }) { Text("Back") }
            val file = shown
            when (file) {
                null -> Components { shown = it }
                LOG -> LogText()
                EFFECT_FILES -> StoredFilesPage(model)
                else -> LicenseText(file)
            }
        }
    }
}

@Composable
private fun Components(onShow: (String) -> Unit) {
    val context = LocalContext.current
    val version = remember { context.packageManager.getPackageInfo(context.packageName, 0).versionName }
    LazyColumn(Modifier.padding(horizontal = 20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item {
            Text("About and licenses", style = MaterialTheme.typography.titleLarge)
            Text("Version $version", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(
                buildAnnotatedString {
                    append("Inspired by Avidemux, the video editor for computers. This app is a separate project and contains none of its code. ")
                    link("https://avidemux.org")
                },
                Modifier.padding(top = 8.dp), style = MaterialTheme.typography.bodyMedium,
            )
            TextButton({ onShow(EFFECT_FILES) }) { Text("Stored effect files") }
            TextButton({ onShow(LOG) }) { Text("Show diagnostic log") }
        }
        items(components) { c ->
            Column(Modifier.fillMaxWidth()) {
                Text(c.name, style = MaterialTheme.typography.titleMedium)
                Text(c.about, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text(
                    buildAnnotatedString {
                        append("Source code: ")
                        link(c.source)
                    },
                    Modifier.padding(top = 4.dp), style = MaterialTheme.typography.bodyMedium,
                )
                c.texts.forEach { TextButton({ onShow(it) }) { Text("Read ${it.replace('-', ' ')}") } }
                HorizontalDivider()
            }
        }
        item {
            Text("Library build", style = MaterialTheme.typography.titleMedium)
            Text(remember { Engine.version() }, Modifier.padding(bottom = 20.dp), style = MaterialTheme.typography.bodySmall)
        }
    }
}

@Composable
private fun AnnotatedString.Builder.link(address: String) {
    val style = SpanStyle(MaterialTheme.colorScheme.primary, textDecoration = TextDecoration.Underline)
    withLink(LinkAnnotation.Url(address, TextLinkStyles(style))) { append(address) }
}

/** Stand for the log and the files of effects where the name of a license could be. */
private const val LOG = "log"
private const val EFFECT_FILES = "effects"

/** Shows exactly what would be shared, so the user can decide. */
@Composable
private fun LogText() {
    val context = LocalContext.current
    val log = (context.applicationContext as App).log
    var cleared by remember { mutableStateOf(0) }
    val text by produceState("", cleared) { value = withContext(Dispatchers.IO) { log.text() } }
    Column(Modifier.padding(horizontal = 16.dp)) {
        Text("Diagnostic log", style = MaterialTheme.typography.titleLarge)
        Text(
            "Describes the phone, the kinds of video you opened and any errors. It contains no file names, places or " +
                "pictures, and stays on this phone unless you share it.",
            style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Row {
            TextButton({
                val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text)
                context.startActivity(Intent.createChooser(send, "Share log"))
            }, enabled = text.isNotEmpty()) { Text("Share") }
            TextButton({ log.clear(); cleared++ }) { Text("Clear") }
        }
        SelectionContainer(Modifier.weight(1f)) {
            Text(
                text, Modifier.verticalScroll(rememberScrollState()).padding(bottom = 20.dp),
                style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
            )
        }
    }
}

@Composable
private fun LicenseText(file: String) {
    val assets = LocalContext.current.assets
    // One item per paragraph, because a whole license is slow to lay out as a single text.
    val paragraphs = remember(file) {
        assets.open("licenses/$file.txt").bufferedReader().use { it.readText() }.replace("\r", "").split("\n\n")
    }
    SelectionContainer {
        LazyColumn(Modifier.padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            items(paragraphs) { p ->
                Text(
                    p.trim('\n').lines().joinToString("\n") { it.trim() },
                    style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                )
            }
        }
    }
}
