package io.github.lumine.melux.windows.data

import io.github.lumine.melux.core.model.SourceAccount
import io.github.lumine.melux.core.model.SourceStatus
import io.github.lumine.melux.core.prefs.AppPreferences
import io.github.lumine.melux.source.script.ScriptMusicProvider
import io.github.lumine.melux.source.script.SourceManager
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

sealed interface AccountLookup {
    data object Loading : AccountLookup
    data class Loaded(val account: SourceAccount?) : AccountLookup
    data class Failed(val message: String) : AccountLookup
}

@OptIn(ExperimentalCoroutinesApi::class)
class SourceSession(
    manager: SourceManager,
    private val preferences: AppPreferences,
    private val scope: CoroutineScope,
) {
    val installed: StateFlow<List<ScriptMusicProvider>> = manager.installed
    private val preferredId = MutableStateFlow<String?>(null)
    val current: StateFlow<ScriptMusicProvider?> =
        combine(installed, preferredId) { providers, id ->
            providers.firstOrNull { it.id == id }
                ?: providers.firstOrNull { it.status == SourceStatus.READY }
                ?: providers.firstOrNull()
        }.stateIn(scope, SharingStarted.Eagerly, null)

    private val accountState = MutableStateFlow<AccountLookup>(AccountLookup.Loading)
    val accountLookup: StateFlow<AccountLookup> = accountState.asStateFlow()
    private var generation = 0L
    private var lookupGeneration = 0L

    init {
        scope.launch { preferences.defaultProviderId.collect { preferredId.value = it } }
        scope.launch {
            current.collectLatest { provider ->
                val sourceGeneration = ++generation
                accountState.value = if (provider == null) AccountLookup.Loaded(null) else AccountLookup.Loading
                if (provider == null) return@collectLatest
                var seen: String? = null
                var first = true
                provider.accountRevision.collect { revision ->
                    if (!first && revision == seen) return@collect
                    first = false
                    seen = revision
                    lookup(provider, sourceGeneration)
                }
            }
        }
    }

    private suspend fun lookup(provider: ScriptMusicProvider, expectedGeneration: Long) {
        if (expectedGeneration != generation || current.value?.instanceId != provider.instanceId) return
        val requestGeneration = ++lookupGeneration
        accountState.value = AccountLookup.Loading
        val result = try {
            AccountLookup.Loaded(provider.account())
        } catch (cancellation: CancellationException) {
            throw cancellation
        } catch (error: Exception) {
            AccountLookup.Failed(error.message ?: "账号状态暂时无法获取")
        }
        if (expectedGeneration == generation && requestGeneration == lookupGeneration && current.value?.instanceId == provider.instanceId) {
            accountState.value = result
        }
    }

    fun select(providerId: String) {
        scope.launch { preferences.setDefaultProviderId(providerId) }
    }

    fun refreshAccount() {
        val provider = current.value ?: return
        val expectedGeneration = generation
        scope.launch { lookup(provider, expectedGeneration) }
    }
}
