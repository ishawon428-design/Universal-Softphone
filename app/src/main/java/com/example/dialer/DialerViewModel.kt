package com.example.dialer

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.core.data.CallRecordEntity
import com.example.core.data.ContactEntity
import com.example.core.data.SoftphoneRepository
import com.example.core.model.CallDirection
import com.example.core.model.CallRoute
import com.example.core.model.CallStatus
import com.example.core.model.RouteType
import com.example.core.model.SimSubscriptionInfo
import com.example.core.model.SipAccountConfig
import com.example.core.model.SipRegistrationState
import com.example.core.model.SoftphonePreferences
import com.example.core.preferences.SettingsPreferencesStore
import com.example.routing.PhoneNumberFormatter
import com.example.routing.RouteDecision
import com.example.routing.SmartCallRouter
import com.example.sip.SipEngine
import com.example.telephony.CellularCallManager
import com.example.telephony.CellularCallResult
import com.example.telephony.SimDiscoveryManager
import com.example.telephony.SimDiscoveryState
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

data class PendingDialRequest(
    val destination: String,
    val displayName: String? = null,
    val selectedSim: SimSubscriptionInfo? = null,
)

data class DialerUiState(
    val input: String = "",
    val formattedPreview: String = "",
    val isSipUriMode: Boolean = false,
    val selectedOverrideRoute: CallRoute? = null,
    val t9Matches: List<ContactEntity> = emptyList(),
    val speedDialMap: Map<Int, ContactEntity> = emptyMap(),
    val searchHistory: List<String> = emptyList(),
    val activeSims: List<SimSubscriptionInfo> = emptyList(),
    val simPermissionRequired: Boolean = false,
    val sipConfig: SipAccountConfig = SipAccountConfig(),
    val sipRegState: SipRegistrationState = SipRegistrationState.Unconfigured,
    val preferences: SoftphonePreferences = SoftphonePreferences(),
    val routePrompt: RouteDecision.PromptUserRoute? = null,
    val sipFallbackPrompt: RouteDecision.ConfirmSipFallback? = null,
)

sealed interface DialerEvent {
    data class ShowMessage(val message: String) : DialerEvent
    data class RequestCallPhonePermission(val pending: PendingDialRequest) : DialerEvent
    data class RequestMicPermissionForSip(val destinationSipUri: String, val displayName: String?) : DialerEvent
    data object OpenInCallScreen : DialerEvent
}

class DialerViewModel(
    private val repository: SoftphoneRepository,
    private val preferencesStore: SettingsPreferencesStore,
    private val simDiscoveryManager: SimDiscoveryManager,
    private val cellularCallManager: CellularCallManager,
    private val sipEngine: SipEngine,
    private val smartCallRouter: SmartCallRouter,
) : ViewModel() {

    private val _input = MutableStateFlow("")
    private val _isSipUriMode = MutableStateFlow(false)
    private val _selectedOverrideRoute = MutableStateFlow<CallRoute?>(null)
    private val _routePrompt = MutableStateFlow<RouteDecision.PromptUserRoute?>(null)
    private val _sipFallbackPrompt = MutableStateFlow<RouteDecision.ConfirmSipFallback?>(null)

    private val _events = MutableSharedFlow<DialerEvent>(extraBufferCapacity = 8)
    val events: SharedFlow<DialerEvent> = _events.asSharedFlow()

    private val baseFlow = combine(
        _input,
        _isSipUriMode,
        _selectedOverrideRoute,
        repository.contactsFlow,
        preferencesStore.searchHistoryFlow,
    ) { input, sipMode, overrideRoute, contacts, history ->
        val matches = if (input.isNotBlank()) T9Matcher.filterContacts(contacts, input).take(6) else emptyList()
        val speedDials = contacts.mapNotNull { c -> c.speedDialSlot?.let { it to c } }.toMap()
        BaseDialerSlice(input, sipMode, overrideRoute, matches, speedDials, history)
    }

    private val routesFlow = combine(
        simDiscoveryManager.state,
        repository.sipAccountFlow,
        sipEngine.registrationState,
        preferencesStore.preferencesFlow,
    ) { simState, sipCfg, sipReg, prefs ->
        val sims = (simState as? SimDiscoveryState.Ready)?.subscriptions.orEmpty()
        val permReq = simState is SimDiscoveryState.PermissionRequired
        RoutesSlice(sims, permReq, sipCfg, sipReg, prefs)
    }

    val uiState: StateFlow<DialerUiState> = combine(
        baseFlow,
        routesFlow,
        _routePrompt,
        _sipFallbackPrompt,
    ) { base, routes, routePrompt, fallbackPrompt ->
        DialerUiState(
            input = base.input,
            formattedPreview = PhoneNumberFormatter.formatInternationalDisplay(base.input),
            isSipUriMode = base.sipMode,
            selectedOverrideRoute = base.overrideRoute,
            t9Matches = base.matches,
            speedDialMap = base.speedDials,
            searchHistory = base.history,
            activeSims = routes.sims,
            simPermissionRequired = routes.permReq,
            sipConfig = routes.sipCfg,
            sipRegState = routes.sipReg,
            preferences = routes.prefs,
            routePrompt = routePrompt,
            sipFallbackPrompt = fallbackPrompt,
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = DialerUiState(),
    )

    fun appendDigit(digit: String) {
        _input.value += digit
    }

    fun setInput(value: String) {
        _input.value = value
    }

    fun backspace() {
        val current = _input.value
        if (current.isNotEmpty()) {
            _input.value = current.dropLast(1)
        }
    }

    fun clearInput() {
        _input.value = ""
    }

    fun toggleSipUriMode() {
        _isSipUriMode.value = !_isSipUriMode.value
    }

    fun selectQuickRoute(route: CallRoute?) {
        _selectedOverrideRoute.value = if (_selectedOverrideRoute.value == route) null else route
    }

    fun refreshSims() {
        simDiscoveryManager.startObserving()
        simDiscoveryManager.refresh()
    }

    fun triggerSpeedDial(slot: Int) {
        viewModelScope.launch {
            val contact = repository.getContactBySpeedDial(slot)
            if (contact == null) {
                _events.emit(DialerEvent.ShowMessage("Speed dial #$slot is unassigned. Assign in Contacts."))
                return@launch
            }
            val dest = contact.phoneNumber.ifBlank { contact.sipUri }
            if (dest.isNotBlank()) {
                _input.value = dest
                initiateCall(dest, contact)
            }
        }
    }

    fun initiateCall(
        rawDestination: String = _input.value,
        contact: ContactEntity? = null,
        explicitRoute: CallRoute? = _selectedOverrideRoute.value,
    ) {
        val trimmed = rawDestination.trim()
        if (trimmed.isEmpty()) {
            _events.tryEmit(DialerEvent.ShowMessage("Enter a phone number or SIP URI to dial."))
            return
        }

        viewModelScope.launch {
            preferencesStore.addSearchHistoryTerm(trimmed)
            val resolvedContact = contact ?: repository.findContactForAddress(trimmed)
            val state = uiState.value

            val decision = smartCallRouter.resolveRoute(
                rawDestination = trimmed,
                routingMode = state.preferences.routingMode,
                defaultSimSubId = state.preferences.defaultSimSubscriptionId,
                activeSims = state.activeSims,
                sipConfig = state.sipConfig,
                sipRegState = state.sipRegState,
                contact = resolvedContact,
                explicitOverrideRoute = explicitRoute,
            )

            when (decision) {
                is RouteDecision.DirectRoute -> executeDirectRoute(decision.route, decision.destination, resolvedContact?.name)
                is RouteDecision.PromptUserRoute -> _routePrompt.value = decision
                is RouteDecision.ConfirmSipFallback -> _sipFallbackPrompt.value = decision
                is RouteDecision.NoRouteAvailable -> _events.emit(DialerEvent.ShowMessage(decision.reason))
            }
        }
    }

    fun confirmPromptRoute(route: CallRoute) {
        val prompt = _routePrompt.value ?: return
        _routePrompt.value = null
        viewModelScope.launch {
            val contact = repository.findContactForAddress(prompt.destination)
            when (route) {
                is CallRoute.SimRoute -> executeDirectRoute(route, prompt.destination, contact?.name)
                is CallRoute.SipRoute -> {
                    val state = uiState.value
                    if (state.sipRegState is SipRegistrationState.Registered) {
                        val sipDest = PhoneNumberFormatter.normalizeSipUri(prompt.destination, state.sipConfig.domain)
                        executeDirectRoute(route, sipDest, contact?.name)
                    } else {
                        _sipFallbackPrompt.value = RouteDecision.ConfirmSipFallback(
                            destination = prompt.destination,
                            sipErrorReason = "SIP account is not registered.",
                            availableSimRoutes = state.activeSims.filter { it.isAvailable }.map { CallRoute.SimRoute(it) },
                        )
                    }
                }
            }
        }
    }

    fun confirmFallbackToSim(simRoute: CallRoute.SimRoute) {
        val fallback = _sipFallbackPrompt.value ?: return
        _sipFallbackPrompt.value = null
        viewModelScope.launch {
            val contact = repository.findContactForAddress(fallback.destination)
            executeDirectRoute(simRoute, PhoneNumberFormatter.stripToDialablePhone(fallback.destination), contact?.name)
        }
    }

    fun retrySipRegistrationFromFallback() {
        _sipFallbackPrompt.value = null
        viewModelScope.launch {
            val (cfg, pwd) = repository.getSipAccountWithPassword()
            if (cfg.isConfigured && !pwd.isNullOrEmpty()) {
                sipEngine.register(cfg, pwd)
                _events.emit(DialerEvent.ShowMessage("Retrying SIP registration with ${cfg.domain}..."))
            } else {
                _events.emit(DialerEvent.ShowMessage("Configure SIP credentials in Settings first."))
            }
        }
    }

    fun dismissPrompts() {
        _routePrompt.value = null
        _sipFallbackPrompt.value = null
    }

    fun onCallPhonePermissionGranted(pending: PendingDialRequest) {
        viewModelScope.launch {
            placeCellularCallNow(pending.destination, pending.selectedSim, pending.displayName)
        }
    }

    fun onMicPermissionResultForSip(destinationSipUri: String, displayName: String?) {
        sipEngine.placeCall(destinationSipUri, displayName)
        _events.tryEmit(DialerEvent.OpenInCallScreen)
    }

    fun clearSearchHistory() {
        viewModelScope.launch { preferencesStore.clearSearchHistory() }
    }

    private suspend fun executeDirectRoute(route: CallRoute, destination: String, displayName: String?) {
        when (route) {
            is CallRoute.SimRoute -> placeCellularCallNow(destination, route.sim, displayName)
            is CallRoute.SipRoute -> {
                _events.emit(DialerEvent.RequestMicPermissionForSip(destination, displayName))
            }
        }
    }

    private suspend fun placeCellularCallNow(
        destination: String,
        sim: SimSubscriptionInfo?,
        displayName: String?,
    ) {
        when (val result = cellularCallManager.placeOutgoingSimCall(destination, sim)) {
            is CellularCallResult.Placed -> {
                repository.recordCall(
                    CallRecordEntity(
                        number = destination,
                        displayName = displayName,
                        timestampMillis = System.currentTimeMillis(),
                        durationSeconds = 0L,
                        direction = CallDirection.OUTGOING.name,
                        status = CallStatus.INITIATED_HANDED_OFF.name,
                        routeType = RouteType.SIM.name,
                        routeLabel = result.simLabel,
                        simSubscriptionId = sim?.subscriptionId,
                    )
                )
                _events.emit(DialerEvent.ShowMessage("Calling via ${result.simLabel}"))
            }

            is CellularCallResult.OpenedSystemDialer -> {
                _events.emit(DialerEvent.ShowMessage(result.reason))
            }

            is CellularCallResult.PermissionRequired -> {
                _events.emit(
                    DialerEvent.RequestCallPhonePermission(
                        PendingDialRequest(destination, displayName, sim)
                    )
                )
            }

            is CellularCallResult.Failed -> {
                _events.emit(DialerEvent.ShowMessage(result.reason))
            }
        }
    }

    private data class BaseDialerSlice(
        val input: String,
        val sipMode: Boolean,
        val overrideRoute: CallRoute?,
        val matches: List<ContactEntity>,
        val speedDials: Map<Int, ContactEntity>,
        val history: List<String>,
    )

    private data class RoutesSlice(
        val sims: List<SimSubscriptionInfo>,
        val permReq: Boolean,
        val sipCfg: SipAccountConfig,
        val sipReg: SipRegistrationState,
        val prefs: SoftphonePreferences,
    )
}
