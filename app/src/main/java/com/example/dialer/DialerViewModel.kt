package com.example.dialer

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.core.data.CallRecordEntity
import com.example.core.data.ContactEndpoint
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
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

data class PendingDialRequest(
    val destination: String,
    val displayName: String? = null,
    val selectedSim: SimSubscriptionInfo? = null,
)

data class NumberSelectionPrompt(
    val contact: ContactEntity,
    val endpoints: List<ContactEndpoint>,
)

data class DialerUiState(
    val input: String = "",
    val formattedPreview: String = "",
    val isSipUriMode: Boolean = false,
    val selectedOverrideRoute: CallRoute? = null,
    val t9Matches: List<ContactEntity> = emptyList(),
    val recentContacts: List<ContactEntity> = emptyList(),
    val speedDialMap: Map<Int, ContactEntity> = emptyMap(),
    val searchHistory: List<String> = emptyList(),
    val activeSims: List<SimSubscriptionInfo> = emptyList(),
    val simPermissionRequired: Boolean = false,
    val sipConfig: SipAccountConfig = SipAccountConfig(),
    val savedSipAccounts: List<SipAccountConfig> = emptyList(),
    val sipRegState: SipRegistrationState = SipRegistrationState.Unconfigured,
    val preferences: SoftphonePreferences = SoftphonePreferences(),
    val routePrompt: RouteDecision.PromptUserRoute? = null,
    val sipFallbackPrompt: RouteDecision.ConfirmSipFallback? = null,
    val numberSelectionPrompt: NumberSelectionPrompt? = null,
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
    private val _numberSelectionPrompt = MutableStateFlow<NumberSelectionPrompt?>(null)

    private val _events = MutableSharedFlow<DialerEvent>(extraBufferCapacity = 16)
    val events: SharedFlow<DialerEvent> = _events.asSharedFlow()

    private val contactDataFlow = combine(
        repository.contactsFlow,
        repository.callRecordsFlow,
        preferencesStore.searchHistoryFlow,
    ) { contacts, records, history ->
        Triple(contacts, records, history)
    }

    private val baseFlow = combine(
        _input,
        _isSipUriMode,
        _selectedOverrideRoute,
        contactDataFlow,
    ) { input, sipMode, overrideRoute, (contacts, records, history) ->
        val matches = if (input.isNotBlank()) T9Matcher.filterContacts(contacts, input).take(6) else emptyList()
        val speedDials = contacts.mapNotNull { c -> c.speedDialSlot?.let { it to c } }.toMap()
        val recentContacts = resolveRecentContacts(contacts, records)
        BaseDialerSlice(input, sipMode, overrideRoute, matches, recentContacts, speedDials, history)
    }

    private val routesFlow = combine(
        simDiscoveryManager.state,
        repository.sipAccountFlow,
        repository.sipAccountsFlow,
        sipEngine.registrationState,
        preferencesStore.preferencesFlow,
    ) { simState, sipCfg, allSips, sipReg, prefs ->
        val sims = (simState as? SimDiscoveryState.Ready)?.subscriptions.orEmpty()
        val permReq = simState is SimDiscoveryState.PermissionRequired
        RoutesSlice(sims, permReq, sipCfg, allSips, sipReg, prefs)
    }

    val uiState: StateFlow<DialerUiState> = combine(
        baseFlow,
        routesFlow,
        _routePrompt,
        _sipFallbackPrompt,
        _numberSelectionPrompt,
    ) { base, routes, routePrompt, fallbackPrompt, numberPrompt ->
        DialerUiState(
            input = base.input,
            formattedPreview = PhoneNumberFormatter.formatInternationalDisplay(base.input),
            isSipUriMode = base.sipMode,
            selectedOverrideRoute = base.overrideRoute,
            t9Matches = base.matches,
            recentContacts = base.recentContacts,
            speedDialMap = base.speedDials,
            searchHistory = base.history,
            activeSims = routes.sims,
            simPermissionRequired = routes.permReq,
            sipConfig = routes.sipCfg,
            savedSipAccounts = routes.allSips,
            sipRegState = routes.sipReg,
            preferences = routes.prefs,
            routePrompt = routePrompt,
            sipFallbackPrompt = fallbackPrompt,
            numberSelectionPrompt = numberPrompt,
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
            initiateCallForContact(contact)
        }
    }

    /**
     * Unified shared calling entry point for Contacts, Favorites, T9 Search, Speed Dial, and Contact Details.
     * Supports multiple phone numbers & SIP URIs, shows a selection dialog when multiple numbers exist,
     * respects per-contact SIP/SIM route preferences, and reports clear errors if no number is saved.
     */
    fun initiateCallForContact(
        contact: ContactEntity,
        explicitRoute: CallRoute? = null,
    ) {
        val endpoints = contact.allCallableEndpoints()
        if (endpoints.isEmpty()) {
            _events.tryEmit(
                DialerEvent.ShowMessage("No phone number or SIP address saved for ${contact.name}.")
            )
            return
        }

        // If contact explicitly prefers SIP and has a single SIP URI, dial via SIP preference directly
        val sipEndpoints = endpoints.filter { it.isSip }
        val phoneEndpoints = endpoints.filter { !it.isSip }
        if (explicitRoute == null && contact.preferredRouteType == RouteType.SIP.name && sipEndpoints.size == 1) {
            initiateCall(rawDestination = sipEndpoints.first().address, contact = contact)
            return
        }

        // If contact explicitly prefers SIM and has a single phone number, dial via SIM preference directly
        if (explicitRoute == null && contact.preferredRouteType == RouteType.SIM.name && phoneEndpoints.size == 1) {
            initiateCall(rawDestination = phoneEndpoints.first().address, contact = contact)
            return
        }

        // Multiple phone numbers (or phone + SIP with no locked route) -> show number-selection dialog
        if (endpoints.size > 1) {
            _numberSelectionPrompt.value = NumberSelectionPrompt(contact = contact, endpoints = endpoints)
            return
        }

        initiateCall(
            rawDestination = endpoints.first().address,
            contact = contact,
            explicitRoute = explicitRoute,
        )
    }

    fun selectContactEndpointToCall(contact: ContactEntity, endpoint: ContactEndpoint) {
        _numberSelectionPrompt.value = null
        initiateCall(rawDestination = endpoint.address, contact = contact)
    }

    /**
     * Unified callback entry point for Recents & Contact Call History.
     * Validates the number, resolves contact route preferences, and routes cleanly through SmartCallRouter.
     */
    fun initiateCallbackForRecord(record: CallRecordEntity) {
        val target = record.number.trim()
        if (target.isEmpty()) {
            _events.tryEmit(DialerEvent.ShowMessage("Cannot call back: phone number is unavailable."))
            return
        }
        viewModelScope.launch {
            val matchedContact = repository.findContactForAddress(target)
            _input.value = target
            initiateCall(rawDestination = target, contact = matchedContact, explicitRoute = null)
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

        val isSipDest = PhoneNumberFormatter.isSipUri(trimmed)
        val dialablePhone = PhoneNumberFormatter.stripToDialablePhone(trimmed)
        if (!isSipDest && dialablePhone.none { it.isDigit() }) {
            _events.tryEmit(DialerEvent.ShowMessage("Invalid phone number or SIP URI: \"$trimmed\"."))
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
                savedSipAccounts = state.savedSipAccounts,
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
        val requiredAccountId = _sipFallbackPrompt.value?.requiredSipAccountId
        _sipFallbackPrompt.value = null
        viewModelScope.launch {
            val pair = if (requiredAccountId != null) {
                sipEngine.unregister()
                repository.setActiveSipAccount(requiredAccountId)
            } else {
                repository.getSipAccountWithPassword()
            }
            if (pair == null) {
                _events.emit(DialerEvent.ShowMessage("Preferred SIP profile not found. Check Settings."))
                return@launch
            }
            val (cfg, pwd) = pair
            if (cfg.isConfigured && !pwd.isNullOrEmpty()) {
                sipEngine.register(cfg.copy(enabled = true), pwd)
                _events.emit(DialerEvent.ShowMessage("Registering '${cfg.effectiveProfileName}' (${cfg.domain})..."))
            } else {
                _events.emit(DialerEvent.ShowMessage("Configure SIP credentials in Settings first."))
            }
        }
    }

    fun dismissPrompts() {
        _routePrompt.value = null
        _sipFallbackPrompt.value = null
        _numberSelectionPrompt.value = null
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

    private fun resolveRecentContacts(
        contacts: List<ContactEntity>,
        records: List<CallRecordEntity>,
    ): List<ContactEntity> {
        if (contacts.isEmpty() || records.isEmpty()) return emptyList()
        val result = mutableListOf<ContactEntity>()
        val seenIds = mutableSetOf<Long>()
        for (rec in records) {
            val recDigits = rec.number.filter(Char::isDigit)
            val match = contacts.firstOrNull { c ->
                c.id !in seenIds && (
                    (c.sipUri.isNotBlank() && c.sipUri.equals(rec.number, ignoreCase = true)) ||
                        (recDigits.length >= 4 && c.phoneNumber.filter(Char::isDigit).let { cd ->
                            cd.length >= 4 && (cd.endsWith(recDigits) || recDigits.endsWith(cd))
                        })
                    )
            }
            if (match != null) {
                result.add(match)
                seenIds.add(match.id)
                if (result.size >= 6) break
            }
        }
        return result
    }

    private data class BaseDialerSlice(
        val input: String,
        val sipMode: Boolean,
        val overrideRoute: CallRoute?,
        val matches: List<ContactEntity>,
        val recentContacts: List<ContactEntity>,
        val speedDials: Map<Int, ContactEntity>,
        val history: List<String>,
    )

    private data class RoutesSlice(
        val sims: List<SimSubscriptionInfo>,
        val permReq: Boolean,
        val sipCfg: SipAccountConfig,
        val allSips: List<SipAccountConfig>,
        val sipReg: SipRegistrationState,
        val prefs: SoftphonePreferences,
    )
}
