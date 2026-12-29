/*
 * Copyright (C) 2026 DevEmperor (Dictate)
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 */

package dev.patrickgold.florisboard.dictate.provider

/**
 * What a downloaded on-device model is used for, once it has landed.
 *
 * Several hundred megabytes take minutes, so the dialog a download was started from is usually closed by
 * then, and only that dialog used to select the model. The settings went on saying "No model downloaded
 * yet" with the model on disk. A fresh install points at OpenAI without a key, so for someone who had
 * skipped the setup wizard every tap on the mic said "No API key set", too.
 *
 * Two answers, both of which only fill a gap:
 *  - the model is selected for the on-device engine when nothing usable is selected there;
 *  - the on-device engine becomes the transcription provider while no provider could transcribe at all.
 *
 * A provider that works is never replaced. That is what #343 was narrowed for: a second model downloaded
 * months later must not move a working setup, quietly, on a screen the user may not look at again.
 *
 * Answered here rather than in the screens so the rules can be tested without Android.
 */
object LocalModelActivation {

    /** The keyring to store, and whether the on-device engine becomes the transcription provider with it. */
    data class Change(val accounts: ProviderAccounts, val takesOver: Boolean)

    /**
     * Whether [providerId] could transcribe right now: its credential is there, or it needs none, or for
     * the on-device engine one of its two models is on disk (the dictation path falls back from the
     * one-shot to the live one).
     */
    fun canTranscribe(
        accounts: ProviderAccounts,
        providerId: String,
        isModelInstalled: (String) -> Boolean,
    ): Boolean {
        if (providerId == ProviderRegistry.LOCAL.id) {
            return ProviderListing.isSetUp(ProviderRegistry.LOCAL, accounts, isModelInstalled)
        }
        val account = accounts.getOrEmpty(providerId)
        return account.hasKey || !account.requiresCredential
    }

    /**
     * The model that reads a finished recording on the phone, [account] being the on-device one.
     *
     * It holds two picks (#233), and someone who only has the live model still records in one go: with real-time
     * off, from the floating button, from a shared file, from the watch. All of those then use the live one, rather
     * than reporting that no model is there. The one-shot pick is the answer when neither is on disk, being the
     * one an error message should name.
     */
    fun modelInUse(account: ProviderAccount, isModelInstalled: (String) -> Boolean): String {
        val oneShot = account.transcriptionModel.ifBlank { ProviderRegistry.LOCAL.defaultTranscriptionModel.orEmpty() }
        if (oneShot.isNotBlank() && isModelInstalled(oneShot)) return oneShot
        return account.realtimeModel.takeIf { it.isNotBlank() && isModelInstalled(it) } ?: oneShot
    }

    /**
     * The same, but for a phrase in [language]: a model that does not know it (GigaAM hears Czech as Russian) gives way
     * to one on the disk that does, the better one first. Without such a model, or with an unknown language, the pick stays.
     */
    fun modelInUse(account: ProviderAccount, language: String?, isModelInstalled: (String) -> Boolean): String {
        val picked = modelInUse(account, isModelInstalled)
        if (speaks(picked, language)) return picked
        val better = LocalModelCatalog.forSetup(language.orEmpty()).picks + LocalModelCatalog.batchOnly
        return better.firstOrNull { !it.isStreaming && speaks(it.id, language) && isModelInstalled(it.id) }?.id ?: picked
    }

    /** The model for a talk of people who speak [languages], where nobody says who speaks next; null while none on the phone knows them all. */
    fun forTalk(languages: List<String>, isModelInstalled: (String) -> Boolean): String? {
        if (languages.isEmpty()) return null
        val better = languages.flatMap { LocalModelCatalog.forSetup(it).picks } + LocalModelCatalog.batchOnly
        return better.firstOrNull { !it.isStreaming && languages.all { code -> code in it.languages } && isModelInstalled(it.id) }?.id
    }

    /** Whether the model knows [language]; true where that cannot be told. */
    fun speaks(modelId: String, language: String?): Boolean {
        val code = language?.lowercase()?.substringBefore('-')?.substringBefore('_')?.ifBlank { null } ?: return true
        return LocalModelCatalog.byId(modelId)?.languages?.takeIf { it.isNotEmpty() }?.let { code in it } ?: true
    }

    /**
     * What changes now that [modelId] has been downloaded, or null when everything stays as it is.
     * [isModelInstalled] answers for the models that were there before it.
     *
     * A one-shot and a live model are selected side by side, so each only looks at its own slot. An id that
     * is not a transcription model changes nothing: Smart Turn is downloaded the same way and transcribes
     * nothing.
     *
     * [chosen] is the setup wizard's: there the model was picked to be the one that transcribes on this phone,
     * so it takes its slot from the model before it. That has to be settled here, when it lands, because the
     * wizard no longer waits for it and is usually over by then. It still does not displace a provider that
     * works: someone who typed in a key while the download ran decided later than this.
     *
     * Except for [insteadOf], the provider that worked when the model was picked. Whoever had one and then said
     * "on my phone" meant instead of it, and it steps aside unless it has been replaced since.
     */
    fun afterDownload(
        modelId: String,
        accounts: ProviderAccounts,
        activeProviderId: String,
        chosen: Boolean = false,
        insteadOf: String? = null,
        isModelInstalled: (String) -> Boolean,
    ): Change? {
        val spec = LocalModelCatalog.byId(modelId) ?: return null
        val takesOver = !canTranscribe(accounts, activeProviderId, isModelInstalled) ||
            (activeProviderId == insteadOf && activeProviderId != ProviderRegistry.LOCAL.id)
        val account = accounts.getOrEmpty(ProviderRegistry.LOCAL.id)
        val selected = if (spec.isStreaming) {
            account.realtimeModel
        } else {
            // A blank one-shot pick is the preset's default, as it is when dictating.
            account.transcriptionModel.ifBlank { ProviderRegistry.LOCAL.defaultTranscriptionModel.orEmpty() }
        }
        if (!chosen && !takesOver && selected.isNotBlank() && isModelInstalled(selected)) return null
        return Change(if (chosen) select(accounts, spec) else fill(accounts, spec), takesOver)
    }

    /** Puts [spec] into the slot of its own kind. */
    private fun fill(accounts: ProviderAccounts, spec: LocalModelSpec) = accounts.edit(ProviderRegistry.LOCAL.id) {
        if (spec.isStreaming) it.copy(realtimeModel = spec.id) else it.copy(transcriptionModel = spec.id)
    }

    /**
     * Makes [spec] *the* model on this phone, which is what picking it in the setup means. A live one takes both
     * slots: in its own alone, a one-shot model from before would go on reading everything that is not live.
     */
    fun select(accounts: ProviderAccounts, spec: LocalModelSpec): ProviderAccounts =
        fill(accounts, spec).edit(ProviderRegistry.LOCAL.id) { it.copy(transcriptionModel = spec.id) }
}
