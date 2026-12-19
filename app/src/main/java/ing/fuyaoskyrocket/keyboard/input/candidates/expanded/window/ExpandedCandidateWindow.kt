/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2025 Fcitx5 for Android Contributors
 */

package ing.fuyaoskyrocket.keyboard.input.candidates.expanded.window

import ing.fuyaoskyrocket.keyboard.input.candidates.candidateStyle

import ing.fuyaoskyrocket.keyboard.utils.alpha
import kotlin.math.roundToInt

import android.content.res.Configuration
import android.view.View
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.RecyclerView
import ing.fuyaoskyrocket.keyboard.R
import ing.fuyaoskyrocket.keyboard.core.KeyStates
import ing.fuyaoskyrocket.keyboard.core.KeySym
import ing.fuyaoskyrocket.keyboard.core.KeySymMapping
import ing.fuyaoskyrocket.keyboard.core.RimeEvent
import ing.fuyaoskyrocket.keyboard.data.prefs.AppPrefs
import ing.fuyaoskyrocket.keyboard.input.bar.ExpandButtonStateMachine.BooleanKey.ExpandedCandidatesEmpty
import ing.fuyaoskyrocket.keyboard.input.bar.ExpandButtonStateMachine.TransitionEvent.ExpandedCandidatesAttached
import ing.fuyaoskyrocket.keyboard.input.bar.ExpandButtonStateMachine.TransitionEvent.ExpandedCandidatesDetached
import ing.fuyaoskyrocket.keyboard.input.bar.KawaiiBarComponent
import ing.fuyaoskyrocket.keyboard.input.broadcast.InputBroadcastReceiver
import ing.fuyaoskyrocket.keyboard.input.candidates.expanded.*
import ing.fuyaoskyrocket.keyboard.input.candidates.horizontal.HorizontalCandidateComponent
import ing.fuyaoskyrocket.keyboard.input.candidates.horizontal.nextCandidatePage
import ing.fuyaoskyrocket.keyboard.input.dependency.inputMethodService
import ing.fuyaoskyrocket.keyboard.input.dependency.inputView
import ing.fuyaoskyrocket.keyboard.input.dependency.rimeConnection
import ing.fuyaoskyrocket.keyboard.input.dependency.theme
import ing.fuyaoskyrocket.keyboard.input.keyboard.KeyboardWindow
import ing.fuyaoskyrocket.keyboard.input.wm.InputWindow
import ing.fuyaoskyrocket.keyboard.input.wm.InputWindowManager
import kotlinx.coroutines.*
import org.mechdancer.dependency.manager.must
import splitties.dimensions.dp

internal class ExpandedCandidateWindow :
    InputWindow.SimpleInputWindow<ExpandedCandidateWindow>(), InputBroadcastReceiver {
    override val scrollsUnderTitle = true
    private val service by manager.inputMethodService()
    private val theme by manager.theme()
    private val rime by manager.rimeConnection()
    private val input by manager.inputView()
    private val bar: KawaiiBarComponent by manager.must()
    private val horizontal: HorizontalCandidateComponent by manager.must()
    private val windows: InputWindowManager by manager.must()
    private val prefs = AppPrefs.getInstance().keyboard
    private var mode = CandidateFilter.All
    private var prefix = ""
    private var words = emptyList<IndexedWord>()
    private var next: Int? = null
    private var load: Job? = null
    private var filtering: Job? = null
    private var failed = false
    private var disposed = false
    private lateinit var adapter: ExpandedCandidatesAdapter
    lateinit var candidateLayout: ExpandedCandidateLayout
        private set

    companion object {
        private const val PAGE = 300
        private val han by lazy {
            HanIndex(ing.fuyaoskyrocket.keyboard.KeyboardApplication.getInstance().resources.openRawResource(R.raw.cjk_meta))
        }
    }

    override fun onCreateView(): View {
        candidateLayout = ExpandedCandidateLayout(context, theme, titleInsetPx, ::choose, ::stroke, ::erase, ::loadMore)
        candidateLayout.recyclerView.addOnScrollListener(object : RecyclerView.OnScrollListener() {
            override fun onScrolled(view: RecyclerView, dx: Int, dy: Int) {
                if (dy > 0 && !view.canScrollVertically(1) && !failed) loadMore()
            }
        })
        return candidateLayout
    }

    fun prepareCandidates() {
        service.freezeModelOrder()
        load?.cancel()
        filtering?.cancel()
        prefix = ""
        mode = CandidateFilter.All
        // Paint the current Rime batch immediately during a drag. The offset-zero
        // request replaces this snapshot instead of appending duplicate indices.
        words = horizontal.adapter.strip.words.take(PAGE).mapIndexed { index, word -> IndexedValue(index, word) }
        next = 0
        configure()
        adapter.submit(listOf(CandidateGroup(null, words)))
        loadMore()
    }

    private fun configure() {
        val list = candidateLayout.recyclerView
        val landscape = context.resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
        val width = windows.view.width
        val flow = mode == CandidateFilter.All && prefs.expandedCandidateStyle.getValue() == ExpandedCandidateStyle.Flexbox
        val style = prefs.candidateStyle()
        val columns = when {
            mode.grouped -> ((width - context.dp(46)) / context.dp(52)).coerceIn(1, 6)
            mode == CandidateFilter.All -> style.columns(landscape, width, context.dp(44))
            else -> maxOf(1, width / context.dp(if (mode == CandidateFilter.Emoji) 58 else 50))
        }
        adapter = ExpandedCandidatesAdapter(theme, mode, flow, columns, ::selectWord, ::showMenu, style)
        list.adapter = null
        list.layoutManager = adapter.manager(context)
        list.adapter = adapter
        candidateLayout.updateFilter(mode, prefix)
    }

    private fun choose(filter: CandidateFilter) {
        if (mode == filter) return
        mode = filter
        configure()
        filter(reset = true)
    }

    private fun stroke(value: String) {
        prefix = if (value.isEmpty()) "" else (prefix + value).take(64)
        candidateLayout.updateFilter(mode, prefix)
        filter(reset = true)
    }

    private fun erase() {
        if (prefix.isEmpty()) {
            service.postRimeJob { sendKey(KeySym(KeySymMapping.KeySym_BackSpace), KeyStates.Virtual) }
        } else {
            prefix = prefix.dropLast(1)
            candidateLayout.updateFilter(mode, prefix)
            filter(reset = true)
        }
    }

    private fun loadMore() {
        val offset = next ?: return
        if (disposed || load?.isActive == true) return
        failed = false
        candidateLayout.status(words.isEmpty(), true, false)
        load = service.lifecycleScope.launch {
            try {
                val page = rime.runOnReady { getCandidates(offset, PAGE) }
                ensureActive()
                val batch = page.mapIndexed { i, word -> IndexedValue(offset + i, word) }
                words = if (offset == 0) batch else words + batch
                next = nextCandidatePage(offset, page.size, PAGE, horizontal.adapter.total)
                filter(reset = false)
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (_: Exception) {
                failed = true
                candidateLayout.status(adapter.itemCount == 0, false, false, failed = true)
            }
        }
    }

    private fun filter(reset: Boolean) {
        filtering?.cancel()
        val source = words
        val selected = mode
        val pattern = prefix
        if (reset) {
            adapter.submit(emptyList())
            candidateLayout.recyclerView.scrollToPosition(0)
        }
        filtering = service.lifecycleScope.launch {
            val groups = withContext(Dispatchers.Default) {
                val index = if (selected.grouped || pattern.isNotEmpty()) han else null
                filterCandidates(source, selected, pattern, index)
            }
            ensureActive()
            adapter.submit(groups)
            val empty = adapter.itemCount == 0
            candidateLayout.status(empty, source.isEmpty() && load?.isActive == true, next != null, failed)
        }
    }

    private fun selectWord(word: IndexedWord) {
        if (!disposed && words.getOrNull(word.index) === word) {
            service.postRimeJob { select(word.index, word.value.text) }
        }
    }

    private fun showMenu(word: IndexedWord, anchor: View) {
        if (!disposed && words.getOrNull(word.index) === word) {
            input.showCandidateActionMenu(word.index, word.value.text, anchor)
        }
    }

    override fun onCandidateUpdate(data: RimeEvent.CandidateListEvent.Data) {
        if (disposed) return
        if (data.candidates.isEmpty()) close() else prepareCandidates()
    }

    override fun onPreeditEmptyStateUpdate(empty: Boolean) {
        if (empty) close()
    }

    private fun close() {
        if (!disposed && windows.isAttached(this)) windows.attachWindow(KeyboardWindow)
    }

    override fun onAttached() {
        bar.expandButtonStateMachine.push(ExpandedCandidatesAttached)
    }

    override fun onDetached() {
        input.dismissCandidateActions()
        disposed = true
        load?.cancel()
        filtering?.cancel()
        words = emptyList()
        if (windows.isAttached(this)) bar.expandButtonStateMachine.push(
            ExpandedCandidatesDetached, ExpandedCandidatesEmpty to !horizontal.canExpand
        )
    }
}
