package com.bcova.namplayer.ui

import android.app.Application
import android.content.Context
import android.net.Uri
import androidx.browser.customtabs.CustomTabsIntent
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.bcova.namplayer.t3k.AuthCallback
import com.bcova.namplayer.t3k.AuthPurpose
import com.bcova.namplayer.t3k.NamedCount
import com.bcova.namplayer.t3k.SearchFilters
import com.bcova.namplayer.t3k.T3kException
import com.bcova.namplayer.t3k.PendingAuth
import com.bcova.namplayer.t3k.Pkce
import com.bcova.namplayer.t3k.SignedOutException
import com.bcova.namplayer.t3k.T3kClient
import com.bcova.namplayer.t3k.T3kConfig
import com.bcova.namplayer.t3k.T3kUser
import com.bcova.namplayer.t3k.BlockTarget
import com.bcova.namplayer.t3k.TokenStore
import com.bcova.namplayer.t3k.Tone
import com.bcova.namplayer.t3k.ToneModel
import com.bcova.namplayer.t3k.buildAuthorizeUrl
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.io.File

/** Screens of the app. The player is always at the bottom of the stack. */
sealed interface Screen {
    data object Player : Screen
    data class Partnership(val target: BlockTarget) : Screen
    data class Library(val target: BlockTarget) : Screen
    data class ToneDetail(val toneId: String, val target: BlockTarget) : Screen
    data class Search(val target: BlockTarget) : Screen
    /** "Sounds like this" and Search by Audio results. */
    data class Similar(val target: BlockTarget) : Screen
    data class Creators(val target: BlockTarget) : Screen
    data object Tuner : Screen
    data object Settings : Screen
    data object Live : Screen
    data object Practice : Screen
}

/** The bottom tabs. */
enum class MainTab(val label: String) { RIG("Rig"), BROWSE("Browse"), PRACTICE("Practice"), LIVE("Live") }

/** Which list the tag/make picker is showing. */
enum class SuggestionKind { TAGS, MAKES }

enum class LibraryTab(val label: String) {
    FAVORITES("Favorites"),
    DOWNLOADED("Downloaded"),
    CREATED("Created"),
    TRENDING("Trending"),
    LATEST("Latest"),
}

/** State of the tone detail screen. */
class ToneDetailState {
    var tone by mutableStateOf<Tone?>(null)
    var models by mutableStateOf<List<ToneModel>>(emptyList())
    var selectedModel by mutableStateOf<ToneModel?>(null)
    var loading by mutableStateOf(true)
    var installing by mutableStateOf(false)
    var error by mutableStateOf<String?>(null)
}

/** Results of "Sounds like this" or Search by Audio. */
class SimilarState(val title: String, val subtitle: String) {
    var items by mutableStateOf<List<com.bcova.namplayer.t3k.SimilarModel>>(emptyList())
    var loading by mutableStateOf(true)
    /** What's happening now ("Uploading the clip…"). */
    var step by mutableStateOf("")
    var error by mutableStateOf<String?>(null)
}

/** A song/recording decoded and ready to cut a clip from. */
data class AudioSource(val name: String, val seconds: Double, val pcm: File)

/** Everything about TONE3000: sign-in, tone lists, tone details, and navigation between screens. */
class T3kViewModel(app: Application) : AndroidViewModel(app) {

    private val tokenStore = TokenStore(app)
    private val client = T3kClient(tokenStore)

    // ---- Navigation
    val backStack = mutableStateListOf<Screen>(Screen.Player)
    val screen: Screen get() = backStack.last()

    fun push(s: Screen) {
        backStack.add(s)
    }

    fun back(): Boolean {
        if (backStack.size <= 1) return false
        backStack.removeAt(backStack.lastIndex)
        return true
    }

    private fun replaceTop(s: Screen) {
        if (backStack.size > 1) backStack.removeAt(backStack.lastIndex)
        backStack.add(s)
    }

    var mainTab by mutableStateOf(MainTab.RIG)
        private set

    fun selectMainTab(tab: MainTab) {
        popToPlayer()
        mainTab = tab
        if (tab == MainTab.BROWSE && signedIn) {
            if (gearFilter != null) { gearFilter = null; refreshList() }
            else if (tones.isEmpty() && !listLoading) refreshList()
            loadUser()
        }
    }

    // ---- Quick preview (the ▶ on a tone): TONE3000's player in a sheet
    var previewTone by mutableStateOf<Tone?>(null)
        private set

    fun preview(tone: Tone) {
        previewTone = tone
    }

    fun closePreview() {
        previewTone = null
    }

    private fun popToPlayer() {
        while (backStack.size > 1) backStack.removeAt(backStack.lastIndex)
    }

    // ---- Account
    var signedIn by mutableStateOf(tokenStore.isSignedIn)
        private set
    var user by mutableStateOf<T3kUser?>(null)
        private set
    var message by mutableStateOf<String?>(null)
        private set

    fun dismissMessage() {
        message = null
    }

    // ---- Library
    var tab by mutableStateOf(LibraryTab.FAVORITES)
        private set
    val tones = mutableStateListOf<Tone>()
    var listLoading by mutableStateOf(false)
        private set
    var listError by mutableStateOf<String?>(null)
        private set
    private var page = 1
    private var totalPages = 1
    private var listJob: Job? = null

    val canLoadMore: Boolean get() = tab.isPaginated && page < totalPages && !listLoading

    private val LibraryTab.isPaginated get() = this != LibraryTab.TRENDING && this != LibraryTab.LATEST

    // ---- Detail
    var detail by mutableStateOf(ToneDetailState())
        private set

    /** Entry point from a signal-chain block: "add or change the tone in this slot". */
    fun openBrowser(target: BlockTarget) {
        if (signedIn) {
            loadUser()
            if (T3kConfig.FULL_CATALOG_SEARCH && target.kind != com.bcova.namplayer.t3k.BlockKind.ANY) {
                // Choosing for a block: straight to search, already filtered to that kind (pedals, amps…).
                openSearch(target)
            } else {
                openLibrary(target)
            }
        } else {
            push(Screen.Partnership(target))
        }
    }

    /** "Your tones" (favorites, downloads…) filtered to the block's kind. */
    fun openLibrary(target: BlockTarget) {
        gearFilter = BlockTarget.gearFor(target.kind)
        push(Screen.Library(target))
        refreshList()
    }

    /** Lists show only this gear type ("pedal", "amp"…); null = all. */
    var gearFilter by mutableStateOf<String?>(null)
        private set

    fun selectGear(gear: String?) {
        if (gear == gearFilter) return
        gearFilter = gear
        refreshList()
    }

    /** Opens TONE3000 in a browser tab. SELECT_TONE also signs the user in if needed. */
    fun launchTone3000(context: Context, purpose: AuthPurpose, target: BlockTarget) {
        val pending = PendingAuth(Pkce.newVerifier(), Pkce.newState(), purpose, target)
        tokenStore.savePending(pending)
        CustomTabsIntent.Builder().setShowTitle(true).build()
            .launchUrl(context, buildAuthorizeUrl(pending))
    }

    // ---- Sign in with a code (backup that doesn't rely on the browser returning to the app)

    /** The code to show while waiting for the user to enter it at tone3000.com/activate. */
    var deviceCode by mutableStateOf<com.bcova.namplayer.t3k.DeviceCode?>(null)
        private set
    var deviceStarting by mutableStateOf(false)
        private set
    private var deviceJob: Job? = null

    fun startCodeSignIn(target: BlockTarget) {
        deviceJob?.cancel()
        deviceJob = viewModelScope.launch {
            deviceStarting = true
            val code = try {
                client.startDeviceSignIn()
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                message = e.message ?: "Couldn't start sign-in."
                null
            } finally {
                deviceStarting = false
            }
            deviceCode = code ?: return@launch
            var wait = code.interval.coerceAtLeast(5) * 1000L
            val deadline = System.currentTimeMillis() + code.expiresIn * 1000L
            while (System.currentTimeMillis() < deadline) {
                delay(wait)
                val answer = try {
                    client.pollDeviceSignIn(code.deviceCode)
                } catch (e: kotlinx.coroutines.CancellationException) {
                    throw e
                } catch (_: Exception) {
                    "authorization_pending" // network hiccup: keep waiting
                }
                when (answer) {
                    null -> {
                        deviceCode = null
                        onSignedIn(target, toneId = null)
                        return@launch
                    }
                    "authorization_pending" -> Unit
                    "slow_down" -> wait += 5000
                    "access_denied" -> { message = "Sign-in was declined."; break }
                    else -> { message = "That code expired. Please try again."; break }
                }
            }
            deviceCode = null
        }
    }

    fun cancelCodeSignIn() {
        deviceJob?.cancel()
        deviceCode = null
        deviceStarting = false
    }

    /** After either sign-in method: show the tone list (TONE3000 design rule 4). */
    private fun onSignedIn(target: BlockTarget, toneId: String?) {
        signedIn = true
        loadUser()
        if (target.isAuto) {
            popToPlayer()
            mainTab = MainTab.BROWSE
        } else {
            if (screen is Screen.Partnership) back()
            if (screen !is Screen.Library && screen !is Screen.Search) openBrowser(target)
        }
        if (toneId != null) {
            push(Screen.ToneDetail(toneId, target))
            openDetail(toneId)
        }
        refreshList()
    }

    /** Called by MainActivity when TONE3000 redirects back to the app. */
    fun handleCallback(uri: Uri) {
        val callback = AuthCallback.parse(uri)
        val pending = tokenStore.takePending()
        if (pending == null || callback.state != pending.state) {
            message = "Sign-in link didn't match. Please try again."
            return
        }
        if (callback.error != null) {
            if (callback.error != "access_denied") message = "TONE3000 sign-in failed: ${callback.error}"
            return
        }
        val code = callback.code ?: return // closed before signing in: nothing to do
        viewModelScope.launch {
            try {
                client.exchangeCode(code, pending.verifier)
                cancelCodeSignIn()
                onSignedIn(pending.target, toneId = callback.toneId?.takeIf { !callback.canceled })
            } catch (e: Exception) {
                message = e.message ?: "Sign-in failed."
            }
        }
    }

    fun signOut() {
        client.signOut()
        signedIn = false
        user = null
        tones.clear()
        popToPlayer()
        mainTab = MainTab.RIG
    }

    private fun loadUser() {
        if (user != null) return
        viewModelScope.launch {
            user = runCatching { client.currentUser() }.getOrNull()
        }
    }

    fun selectTab(newTab: LibraryTab) {
        if (tab == newTab) return
        tab = newTab
        refreshList()
    }

    fun refreshList() {
        page = 1
        totalPages = 1
        tones.clear()
        fetchPage()
    }

    fun loadMore() {
        if (!canLoadMore) return
        page++
        fetchPage()
    }

    private fun fetchPage() {
        listJob?.cancel()
        val forTab = tab
        val gear = gearFilter
        listJob = viewModelScope.launch {
            listLoading = true
            listError = null
            try {
                val newTones = when (forTab) {
                    LibraryTab.TRENDING -> client.trending(gear)
                    // "Latest" can't be filtered by TONE3000, so filter it here.
                    LibraryTab.LATEST -> client.latest().filter { gear == null || it.gear == gear || (gear == "amp" && it.gear == "amp-cab") }
                    else -> {
                        val result = when (forTab) {
                            LibraryTab.FAVORITES -> client.favorited(page, gear)
                            LibraryTab.DOWNLOADED -> client.downloaded(page, gear)
                            else -> client.created(page, gear)
                        }
                        totalPages = result.totalPages
                        result.data
                    }
                }
                tones.addAll(newTones.filter { new -> tones.none { it.id == new.id } })
            } catch (e: SignedOutException) {
                handleSignedOut(e)
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e // switched tabs: not an error
            } catch (e: Exception) {
                listError = e.message ?: "Couldn't load tones."
            } finally {
                listLoading = false
            }
        }
    }

    fun openTone(tone: Tone, target: BlockTarget) {
        push(Screen.ToneDetail(tone.id, target))
        openDetail(tone.id, tone)
    }

    private fun openDetail(toneId: String, known: Tone? = null) {
        val state = ToneDetailState().apply { tone = known }
        detail = state
        viewModelScope.launch {
            try {
                val tone = known ?: client.tone(toneId)
                state.tone = tone
                if (!tone.isSupported) {
                    state.error = "${tone.formatLabel} tones aren't supported yet. This app plays NAM and IR tones."
                } else {
                    val models = client.models(tone)
                    state.models = models
                    state.selectedModel = models.firstOrNull()
                    if (models.isEmpty()) state.error = "This tone has no downloadable models."
                }
            } catch (e: SignedOutException) {
                handleSignedOut(e)
            } catch (e: Exception) {
                state.error = e.message ?: "Couldn't load this tone."
            } finally {
                state.loading = false
            }
        }
    }

    fun retryDetail() {
        val s = screen
        if (s is Screen.ToneDetail) openDetail(s.toneId)
    }

    /**
     * Downloads the chosen model and loads it into the engine via [install].
     * [install] returns null on success or an error message.
     */
    fun installSelected(install: suspend (file: File, tone: Tone, model: ToneModel, target: BlockTarget) -> String?) {
        val state = detail
        val tone = state.tone ?: return
        val model = state.selectedModel ?: return
        val target = (screen as? Screen.ToneDetail)?.target ?: return
        viewModelScope.launch {
            state.installing = true
            state.error = null
            try {
                val ext = if (tone.format == Tone.FORMAT_IR) "wav" else "nam"
                val file = File(getApplication<Application>().cacheDir, "t3k/${model.id}.$ext")
                if (!file.exists()) client.download(model, file)
                val error = install(file, tone, model, target)
                if (error == null) {
                    previewTone = null
                    popToPlayer()
                    mainTab = MainTab.RIG // show the tone in the chain
                } else {
                    state.error = error
                }
            } catch (e: SignedOutException) {
                handleSignedOut(e)
            } catch (e: Exception) {
                state.error = e.message ?: "Download failed."
            } finally {
                state.installing = false
            }
        }
    }

    // ---- Favorites (heart button; only when T3kConfig.IN_APP_FAVORITES is on)

    /** Favorites changed in the app, so lists show them right away. */
    private val favoriteOverrides = mutableStateMapOf<String, Boolean>()

    fun isFavorite(tone: Tone): Boolean = favoriteOverrides[tone.id] ?: tone.isFavorite

    fun toggleFavorite(tone: Tone) {
        val newValue = !isFavorite(tone)
        favoriteOverrides[tone.id] = newValue
        updateFavoritesList(tone, newValue)
        viewModelScope.launch {
            try {
                client.setFavorite(tone.id, newValue)
            } catch (e: SignedOutException) {
                favoriteOverrides[tone.id] = !newValue
                updateFavoritesList(tone, !newValue)
                handleSignedOut(e)
            } catch (e: Exception) {
                // Undo, and say why.
                favoriteOverrides[tone.id] = !newValue
                updateFavoritesList(tone, !newValue)
                message = e.message ?: "Couldn't update favorites."
            }
        }
    }

    /** Keeps the Favorites tab in step without waiting for TONE3000. */
    private fun updateFavoritesList(tone: Tone, favorite: Boolean) {
        if (tab != LibraryTab.FAVORITES) return // it reloads when you open the tab
        if (favorite) {
            if (tones.none { it.id == tone.id }) tones.add(0, tone)
        } else {
            tones.removeAll { it.id == tone.id }
        }
    }

    // ---- Full-catalog search (only when T3kConfig.FULL_CATALOG_SEARCH is on)

    var filters by mutableStateOf(SearchFilters())
        private set
    val results = mutableStateListOf<Tone>()
    var resultsTotal by mutableIntStateOf(0)
        private set
    var searchLoading by mutableStateOf(false)
        private set
    var searchError by mutableStateOf<String?>(null)
        private set
    private var searchPage = 1
    private var searchTotalPages = 1
    private var searchJob: Job? = null

    val canSearchMore: Boolean get() = searchPage < searchTotalPages && !searchLoading

    private var searchKind: com.bcova.namplayer.t3k.BlockKind? = null

    fun openSearch(target: BlockTarget) {
        push(Screen.Search(target))
        // Start with filters that fit the block being filled; keep the last search for the same kind.
        if (results.isEmpty() || searchKind != target.kind) {
            searchKind = target.kind
            updateFilters(SearchFilters(format = target.kind.format, gears = target.kind.gears))
        }
    }

    /** Typing: wait until the user pauses, to stay well under the 100 requests/minute limit. */
    fun setQuery(query: String) = updateFilters(filters.copy(query = query), debounceMs = 450)

    fun updateFilters(newFilters: SearchFilters, debounceMs: Long = 0) {
        filters = newFilters
        searchJob?.cancel()
        searchJob = viewModelScope.launch {
            if (debounceMs > 0) delay(debounceMs)
            searchPage = 1
            searchTotalPages = 1
            results.clear()
            fetchSearchPage()
        }
    }

    fun clearFilters() = updateFilters(SearchFilters(query = filters.query, sort = filters.sort, format = filters.format))

    fun searchMore() {
        if (!canSearchMore) return
        searchPage++
        searchJob = viewModelScope.launch { fetchSearchPage() }
    }

    fun retrySearch() = updateFilters(filters)

    private suspend fun fetchSearchPage() {
        searchLoading = true
        searchError = null
        try {
            val page = client.search(filters, searchPage)
            searchTotalPages = page.totalPages
            resultsTotal = page.total
            results.addAll(page.data.filter { new -> results.none { it.id == new.id } })
        } catch (e: SignedOutException) {
            handleSignedOut(e)
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            searchError = e.message ?: "Search failed."
        } finally {
            searchLoading = false
        }
    }

    // Tag / make picker suggestions
    val suggestions = mutableStateListOf<NamedCount>()
    var suggestionsLoading by mutableStateOf(false)
        private set
    private var suggestionJob: Job? = null

    fun loadSuggestions(kind: SuggestionKind, query: String) {
        suggestionJob?.cancel()
        suggestionJob = viewModelScope.launch {
            delay(300)
            suggestionsLoading = true
            try {
                val list = if (kind == SuggestionKind.TAGS) client.tags(query) else client.makes(query)
                suggestions.clear()
                suggestions.addAll(list)
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (_: Exception) {
                suggestions.clear()
            } finally {
                suggestionsLoading = false
            }
        }
    }

    // ---- Sounds like this (Tone2Vec "Related tones")

    var similar by mutableStateOf(SimilarState("", ""))
        private set

    /** Only A2 captures have a sound fingerprint, so this needs one. */
    fun canFindSimilar(state: ToneDetailState): Boolean =
        state.tone?.format == com.bcova.namplayer.t3k.Tone.FORMAT_NAM && state.models.any { it.architecture == "2" }

    fun findSimilar(target: BlockTarget) {
        val state = detail
        val tone = state.tone ?: return
        val model = state.selectedModel?.takeIf { it.architecture == "2" } ?: state.models.firstOrNull { it.architecture == "2" } ?: return
        val s = SimilarState("Sounds like this", "Captures that sound like ${tone.title}")
        similar = s
        push(Screen.Similar(target))
        viewModelScope.launch {
            try {
                s.items = client.similarToModel(model.id)
                if (s.items.isEmpty()) s.error = "No close matches yet. New captures take up to an hour to be indexed."
            } catch (e: SignedOutException) {
                handleSignedOut(e)
            } catch (e: Exception) {
                s.error = if ((e as? T3kException)?.status == 404) "TONE3000 hasn't analyzed this capture's sound yet. Try again later."
                else e.message ?: "Couldn't find similar tones."
            } finally {
                s.loading = false
            }
        }
    }

    // ---- Search by Audio

    var audioSource by mutableStateOf<AudioSource?>(null)
        private set
    var audioDecoding by mutableStateOf<Float?>(null)
        private set

    /** Step 1: decode the picked file so the user can choose which part to use. */
    fun openAudioFile(uri: android.net.Uri, name: String) {
        viewModelScope.launch {
            audioDecoding = 0f
            try {
                val pcm = File(getApplication<Application>().cacheDir, "audio-search/source.pcm").apply { parentFile?.mkdirs() }
                val frames = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                    com.bcova.namplayer.audio.TrackLibrary(getApplication()).decodeToPcm(uri, pcm) { p -> audioDecoding = p }
                }
                val seconds = frames.toDouble() / com.bcova.namplayer.audio.AudioClip.RATE
                if (seconds < com.bcova.namplayer.audio.AudioClip.MIN_SECONDS) {
                    message = "That file is shorter than 2 seconds."
                } else {
                    audioSource = AudioSource(name, seconds, pcm)
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                message = "Couldn't read that file: ${e.message ?: "unknown format"}."
            } finally {
                audioDecoding = null
            }
        }
    }

    fun closeAudioSource() {
        audioSource = null
    }

    /** Step 2: cut the clip, send it to TONE3000, and list the captures that sound closest. */
    fun searchByAudio(startSeconds: Double, seconds: Double, target: BlockTarget) {
        val source = audioSource ?: return
        audioSource = null
        val s = SimilarState("Search by audio", "Closest captures to \"${source.name}\"")
        s.step = "Preparing the clip…"
        similar = s
        push(Screen.Similar(target))
        viewModelScope.launch {
            try {
                val wav = File(getApplication<Application>().cacheDir, "audio-search/clip.wav")
                kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                    com.bcova.namplayer.audio.AudioClip.writeClip(source.pcm, startSeconds, seconds, wav)
                }
                s.step = "Uploading the clip…"
                val vector = client.embedAudio(wav)
                s.step = "Finding matching captures…"
                val gears = target.kind.gears // choosing for an amp block: amps only; from Browse: everything
                s.items = client.similarToEmbedding(vector.embedding, gears)
                if (s.items.isEmpty()) s.error = "No matches. Try a part where the guitar plays on its own."
            } catch (e: SignedOutException) {
                handleSignedOut(e)
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                s.error = e.message ?: "Search by audio failed."
            } finally {
                s.loading = false
            }
        }
    }

    // ---- Top creators

    val creators = mutableStateListOf<com.bcova.namplayer.t3k.PublicUser>()
    var creatorSort by mutableStateOf("tones")
        private set
    var creatorQuery by mutableStateOf("")
        private set
    var creatorsLoading by mutableStateOf(false)
        private set
    var creatorsError by mutableStateOf<String?>(null)
        private set
    private var creatorPage = 1
    private var creatorPages = 1
    private var creatorJob: Job? = null
    val canLoadMoreCreators: Boolean get() = creatorPage < creatorPages && !creatorsLoading

    fun openCreators(target: BlockTarget) {
        push(Screen.Creators(target))
        if (creators.isEmpty()) reloadCreators()
    }

    fun chooseCreatorSort(sort: String) {
        if (sort == creatorSort) return
        creatorSort = sort
        reloadCreators()
    }

    fun searchCreators(query: String) {
        creatorQuery = query
        reloadCreators(debounceMs = 450)
    }

    private fun reloadCreators(debounceMs: Long = 0) {
        creatorJob?.cancel()
        creatorJob = viewModelScope.launch {
            if (debounceMs > 0) delay(debounceMs)
            creatorPage = 1
            creatorPages = 1
            creators.clear()
            fetchCreators()
        }
    }

    fun moreCreators() {
        if (!canLoadMoreCreators) return
        creatorPage++
        creatorJob = viewModelScope.launch { fetchCreators() }
    }

    private suspend fun fetchCreators() {
        creatorsLoading = true
        creatorsError = null
        try {
            val page = client.users(creatorSort, creatorQuery, creatorPage)
            creatorPages = page.totalPages
            creators.addAll(page.data.filter { new -> creators.none { it.id == new.id } })
        } catch (e: SignedOutException) {
            handleSignedOut(e)
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            creatorsError = e.message ?: "Couldn't load creators."
        } finally {
            creatorsLoading = false
        }
    }

    /** A creator's tones: the search screen, filtered to them. */
    fun openCreator(username: String, target: BlockTarget) {
        push(Screen.Search(target))
        searchKind = target.kind
        updateFilters(SearchFilters(creators = setOf(username), format = target.kind.format.takeUnless { target.isAuto }))
    }

    private fun handleSignedOut(e: SignedOutException) {
        signedIn = false
        user = null
        message = e.message
        val target = when (val s = screen) {
            is Screen.Library -> s.target
            is Screen.ToneDetail -> s.target
            is Screen.Search -> s.target
            is Screen.Similar -> s.target
            is Screen.Creators -> s.target
            else -> BlockTarget.AUTO
        }
        popToPlayer()
        if (target.isAuto) mainTab = MainTab.BROWSE // the Browse tab shows the sign-in card itself
        else push(Screen.Partnership(target))
    }
}
