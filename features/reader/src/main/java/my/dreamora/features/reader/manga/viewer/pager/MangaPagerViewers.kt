package my.dreamora.features.reader.manga.viewer.pager

import android.content.Context
import kotlinx.coroutines.CoroutineScope
import my.dreamora.core.appPreferences.AppPreferences
import my.dreamora.features.reader.manga.viewer.Viewer
import my.dreamora.features.reader.tools.PageImageLoader

/**
 * Фабрика пейджер-вьюеров — порт tachiyomisy PagerViewers.
 * WEBTOON-режим обслуживается webtoon-вьюером и в фабрику не попадает.
 *
 * [ltr] — направление листания: false (по умолчанию) — R2L, как принято для
 * манги (первая страница справа); true — LTR для западных комиксов.
 */
internal fun createPagerViewer(
    context: Context,
    pageImageLoader: PageImageLoader,
    config: AppPreferences,
    scope: CoroutineScope,
    ltr: Boolean = false,
): Viewer {
    return if (ltr) {
        MangaLTRPagerViewer(context, pageImageLoader, config, scope)
    } else {
        MangaR2LPagerViewer(context, pageImageLoader, config, scope)
    }
}

/**
 * Горизонтальный справа-налево пейджер (reverseLayout — первая страница
 * справа). Тап-зоны семантические (PREV/NEXT из навигатора), поэтому
 * moveLeft/moveRight развёрнуты: левая = следующая страница, правая =
 * предыдущая (как в tachiyomisy R2L).
 */
internal class MangaR2LPagerViewer(
    context: Context,
    pageImageLoader: PageImageLoader,
    appPreferences: AppPreferences,
    scope: CoroutineScope,
) : MangaPagerViewer(context, pageImageLoader, appPreferences, scope) {

    override val isHorizontal: Boolean = true

    override val reverseLayout: Boolean = true

    override fun moveRight(): Boolean = prevPage()

    override fun moveLeft(): Boolean = nextPage()
}

/**
 * Горизонтальный слева-направо пейджер (западные комиксы): первая страница
 * слева, листание вправо. Тап-зоны остаются семантическими — правая зона
 * ведёт вперёд, левая назад.
 */
internal class MangaLTRPagerViewer(
    context: Context,
    pageImageLoader: PageImageLoader,
    appPreferences: AppPreferences,
    scope: CoroutineScope,
) : MangaPagerViewer(context, pageImageLoader, appPreferences, scope) {

    override val isHorizontal: Boolean = true

    override val reverseLayout: Boolean = false

    override fun moveRight(): Boolean = nextPage()

    override fun moveLeft(): Boolean = prevPage()
}
