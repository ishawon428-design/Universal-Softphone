package com.example.routing

import android.telephony.PhoneNumberUtils
import com.example.core.data.ContactEntity
import com.example.core.model.CallRoute
import com.example.core.model.RouteType
import com.example.core.model.RoutingMode
import com.example.core.model.SimSubscriptionInfo
import com.example.core.model.SipAccountConfig
import com.example.core.model.SipRegistrationState
import java.util.Locale

object PhoneNumberFormatter {
    private val sipUriRegex = Regex("^(sip:|sips:)?[^\\s@]+@[^\\s@]+\\.[^\\s@]+$", RegexOption.IGNORE_CASE)

    fun isSipUri(input: String): Boolean {
        val trimmed = input.trim()
        return trimmed.startsWith("sip:", ignoreCase = true) ||
            trimmed.startsWith("sips:", ignoreCase = true) ||
            sipUriRegex.matches(trimmed)
    }

    fun normalizeSipUri(input: String, defaultDomain: String): String {
        val trimmed = input.trim()
        if (trimmed.startsWith("sip:", ignoreCase = true) || trimmed.startsWith("sips:", ignoreCase = true)) {
            return trimmed
        }
        return if (trimmed.contains("@")) {
            "sip:$trimmed"
        } else {
            val cleanedUser = trimmed.filter { it.isDigit() || it == '+' || it == '*' || it == '#' }
            if (defaultDomain.isNotBlank()) "sip:$cleanedUser@$defaultDomain" else cleanedUser
        }
    }

    fun formatInternationalDisplay(input: String, countryIso: String = Locale.getDefault().country): String {
        val trimmed = input.trim()
        if (trimmed.isEmpty() || isSipUri(trimmed)) return trimmed
        return runCatching {
            PhoneNumberUtils.formatNumber(trimmed, countryIso.ifBlank { "US" }) ?: trimmed
        }.getOrDefault(trimmed)
    }

    fun stripToDialablePhone(input: String): String {
        val trimmed = input.trim()
        if (isSipUri(trimmed)) return trimmed
        return buildString {
            trimmed.forEachIndexed { index, ch ->
                if (ch.isDigit() || ch == '*' || ch == '#' || (ch == '+' && index == 0)) {
                    append(ch)
                }
            }
        }
    }
}

sealed interface RouteDecision {
    data class DirectRoute(
        val route: CallRoute,
        val destination: String,
    ) : RouteDecision

    data class PromptUserRoute(
        val availableRoutes: List<CallRoute>,
        val destination: String,
        val recommendedRoute: CallRoute?,
    ) : RouteDecision

    /**
     * Never silently fall back from a failed/unregistered SIP route to a paid cellular SIM.
     * Always surface this decision so the user explicitly confirms before switching to SIM.
     */
    data class ConfirmSipFallback(
        val destination: String,
        val sipErrorReason: String,
        val availableSimRoutes: List<CallRoute.SimRoute>,
        val requiredSipAccountId: Int? = null,
    ) : RouteDecision

    data class NoRouteAvailable(
        val reason: String,
        val isSipOnlyDestination: Boolean,
    ) : RouteDecision
}

class SmartCallRouter {

    fun resolveRoute(
        rawDestination: String,
        routingMode: RoutingMode,
        defaultSimSubId: Int?,
        activeSims: List<SimSubscriptionInfo>,
        sipConfig: SipAccountConfig,
        sipRegState: SipRegistrationState,
        contact: ContactEntity? = null,
        explicitOverrideRoute: CallRoute? = null,
        savedSipAccounts: List<SipAccountConfig> = emptyList(),
    ): RouteDecision {
        val trimmed = rawDestination.trim()
        if (trimmed.isEmpty()) {
            return RouteDecision.NoRouteAvailable("Enter a phone number or SIP URI.", false)
        }

        val isSipDestination = PhoneNumberFormatter.isSipUri(trimmed)
        val simRoutes = activeSims.filter { it.isAvailable }.map { CallRoute.SimRoute(it) }
        val isSipRegistered = sipRegState is SipRegistrationState.Registered
        val sipRoute = if (sipConfig.isConfigured) {
            CallRoute.SipRoute(
                sipUri = sipConfig.sipUri,
                domain = sipConfig.domain,
                transport = sipConfig.transport,
                isRegistered = isSipRegistered,
                accountId = sipConfig.id,
                profileName = sipConfig.effectiveProfileName,
            )
        } else {
            null
        }

        // 1. Explicit user pick from route sheet or quick pill override
        if (explicitOverrideRoute != null) {
            return when (explicitOverrideRoute) {
                is CallRoute.SimRoute -> {
                    if (isSipDestination) {
                        RouteDecision.NoRouteAvailable(
                            reason = "SIP URIs cannot be placed over cellular SIM lines.",
                            isSipOnlyDestination = true,
                        )
                    } else {
                        RouteDecision.DirectRoute(
                            route = explicitOverrideRoute,
                            destination = PhoneNumberFormatter.stripToDialablePhone(trimmed),
                        )
                    }
                }
                is CallRoute.SipRoute -> {
                    if (isSipRegistered) {
                        RouteDecision.DirectRoute(
                            route = explicitOverrideRoute,
                            destination = PhoneNumberFormatter.normalizeSipUri(trimmed, sipConfig.domain),
                        )
                    } else {
                        RouteDecision.ConfirmSipFallback(
                            destination = trimmed,
                            sipErrorReason = describeSipFailure(sipRegState),
                            availableSimRoutes = if (isSipDestination) emptyList() else simRoutes,
                        )
                    }
                }
            }
        }

        // 2. SIP URI rule: always route over SIP, never cellular
        if (isSipDestination) {
            if (sipRoute != null && isSipRegistered) {
                return RouteDecision.DirectRoute(
                    route = sipRoute,
                    destination = PhoneNumberFormatter.normalizeSipUri(trimmed, sipConfig.domain),
                )
            }
            return RouteDecision.NoRouteAvailable(
                reason = if (sipRoute == null) {
                    "Configure and register a SIP account in Settings to call SIP URIs."
                } else {
                    "SIP account is not registered (${describeSipFailure(sipRegState)}). SIP URIs cannot fall back to SIM."
                },
                isSipOnlyDestination = true,
            )
        }

        val normalizedPhone = PhoneNumberFormatter.stripToDialablePhone(trimmed)

        // 3. Contact-specific route preference (supports preferred SIM and preferred SIP profile)
        if (contact?.preferredRouteType != null) {
            when (contact.preferredRouteType) {
                RouteType.SIP.name -> {
                    val preferredSipId = contact.preferredSipAccountId
                    val preferredProfile = preferredSipId?.let { id ->
                        savedSipAccounts.firstOrNull { it.id == id }
                    }
                    val activeMatchesPreferred = preferredSipId == null || sipConfig.id == preferredSipId

                    if (sipRoute != null && isSipRegistered && activeMatchesPreferred) {
                        return RouteDecision.DirectRoute(
                            route = sipRoute,
                            destination = PhoneNumberFormatter.normalizeSipUri(
                                contact.sipUri.ifBlank { normalizedPhone },
                                sipConfig.domain
                            ),
                        )
                    }

                    val reason = if (!activeMatchesPreferred && preferredProfile != null) {
                        "Contact prefers SIP profile '${preferredProfile.effectiveProfileName}', which is not currently active."
                    } else {
                        "Contact prefers SIP, but ${describeSipFailure(sipRegState)}."
                    }
                    return RouteDecision.ConfirmSipFallback(
                        destination = contact.sipUri.ifBlank { normalizedPhone },
                        sipErrorReason = reason,
                        availableSimRoutes = if (contact.phoneNumber.isNotBlank() || !isSipDestination) simRoutes else emptyList(),
                        requiredSipAccountId = if (!activeMatchesPreferred) preferredSipId else null,
                    )
                }
                RouteType.SIM.name -> {
                    val preferredSim = simRoutes.firstOrNull {
                        it.sim.subscriptionId == contact.preferredSimSubscriptionId
                    } ?: simRoutes.firstOrNull()
                    if (preferredSim != null) {
                        return RouteDecision.DirectRoute(preferredSim, normalizedPhone)
                    }
                }
            }
        }

        val allRoutes = buildList<CallRoute> {
            addAll(simRoutes)
            if (sipRoute != null) add(sipRoute)
        }

        if (allRoutes.isEmpty()) {
            return RouteDecision.NoRouteAvailable(
                reason = "No active SIM/eSIM detected and no SIP account configured.",
                isSipOnlyDestination = false,
            )
        }

        val pinnedSim = simRoutes.firstOrNull { it.sim.subscriptionId == defaultSimSubId }
            ?: simRoutes.firstOrNull()

        // 4. Global Routing Mode
        return when (routingMode) {
            RoutingMode.ASK_EVERY_TIME -> {
                RouteDecision.PromptUserRoute(
                    availableRoutes = allRoutes,
                    destination = normalizedPhone,
                    recommendedRoute = pinnedSim ?: sipRoute,
                )
            }

            RoutingMode.SIM_PREFERRED -> {
                if (pinnedSim != null) {
                    RouteDecision.DirectRoute(pinnedSim, normalizedPhone)
                } else if (sipRoute != null && isSipRegistered) {
                    RouteDecision.DirectRoute(
                        route = sipRoute,
                        destination = PhoneNumberFormatter.normalizeSipUri(normalizedPhone, sipConfig.domain),
                    )
                } else {
                    RouteDecision.NoRouteAvailable(
                        reason = "No active SIM available and SIP is not registered.",
                        isSipOnlyDestination = false,
                    )
                }
            }

            RoutingMode.SIP_PREFERRED -> {
                if (sipRoute != null && isSipRegistered) {
                    RouteDecision.DirectRoute(
                        route = sipRoute,
                        destination = PhoneNumberFormatter.normalizeSipUri(normalizedPhone, sipConfig.domain),
                    )
                } else {
                    // Strict rule: never silently switch to paid cellular SIM
                    RouteDecision.ConfirmSipFallback(
                        destination = normalizedPhone,
                        sipErrorReason = describeSipFailure(sipRegState),
                        availableSimRoutes = simRoutes,
                    )
                }
            }

            RoutingMode.DEFAULT_SIM -> {
                if (pinnedSim != null) {
                    RouteDecision.DirectRoute(pinnedSim, normalizedPhone)
                } else {
                    RouteDecision.NoRouteAvailable(
                        reason = "Default SIM is unavailable or missing.",
                        isSipOnlyDestination = false,
                    )
                }
            }

            RoutingMode.DEFAULT_SIP -> {
                if (sipRoute != null && isSipRegistered) {
                    RouteDecision.DirectRoute(
                        route = sipRoute,
                        destination = PhoneNumberFormatter.normalizeSipUri(normalizedPhone, sipConfig.domain),
                    )
                } else {
                    RouteDecision.ConfirmSipFallback(
                        destination = normalizedPhone,
                        sipErrorReason = describeSipFailure(sipRegState),
                        availableSimRoutes = simRoutes,
                    )
                }
            }
        }
    }

    private fun describeSipFailure(state: SipRegistrationState): String = when (state) {
        is SipRegistrationState.Unconfigured -> "SIP account is not configured"
        is SipRegistrationState.Unregistered -> "SIP account is currently unregistered"
        is SipRegistrationState.Registering -> "SIP registration is still in progress"
        is SipRegistrationState.Failed -> buildString {
            if (state.responseCode != null) append("SIP ${state.responseCode}: ")
            append(state.reason)
        }
        is SipRegistrationState.Registered -> "Registered"
    }
}
