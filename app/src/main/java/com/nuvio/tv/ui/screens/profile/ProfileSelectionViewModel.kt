package com.nuvio.tv.ui.screens.profile

import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.nuvio.tv.core.profile.ProfileManager
import com.nuvio.tv.core.sync.ProfileSettingsSyncService
import com.nuvio.tv.core.sync.ProfileSyncService
import com.nuvio.tv.core.sync.SetProfilePinResult
import com.nuvio.tv.data.local.ProfileLockStateDataStore
import com.nuvio.tv.data.remote.supabase.AvatarCatalogItem
import com.nuvio.tv.data.remote.supabase.AvatarRepository
import com.nuvio.tv.data.remote.supabase.ProfileBackgroundCatalogItem
import com.nuvio.tv.data.remote.supabase.ProfileBackgroundRepository
import com.nuvio.tv.data.remote.supabase.SupabaseProfilePinVerifyResult
import com.nuvio.tv.data.repository.MemberAccessRepository
import com.nuvio.tv.domain.model.CosmeticEntitlement
import com.nuvio.tv.domain.model.UserProfile
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

sealed interface CreateProfileResult {
    data class Created(
        val profile: UserProfile,
        val settingsCopyResult: Result<Unit>?
    ) : CreateProfileResult

    data object Failed : CreateProfileResult
    data class Error(val reason: String) : CreateProfileResult
}

@HiltViewModel
class ProfileSelectionViewModel @Inject constructor(
    private val profileManager: ProfileManager,
    private val profileSyncService: ProfileSyncService,
    private val profileSettingsSyncService: ProfileSettingsSyncService,
    private val avatarRepository: AvatarRepository,
    private val profileBackgroundRepository: ProfileBackgroundRepository,
    memberAccessRepository: MemberAccessRepository,
    private val profileLockStateDataStore: ProfileLockStateDataStore,
    private val themeDataStore: com.nuvio.tv.data.local.ThemeDataStore,
    private val profileBackup: com.nuvio.tv.core.fvaccount.ProfileBackup,
    private val forbiddenAccount: com.nuvio.tv.core.fvaccount.ForbiddenAccount,
    private val localPins: com.nuvio.tv.core.profile.LocalProfilePinStore
) : ViewModel() {
    val activeProfileId: StateFlow<Int> = profileManager.activeProfileId
    val profiles: StateFlow<List<UserProfile>> = profileManager.profiles

    val canAddProfile: Boolean
        get() = profileManager.canCreateProfile

    private val _avatarCatalog = MutableStateFlow<List<AvatarCatalogItem>>(emptyList())
    val avatarCatalog: StateFlow<List<AvatarCatalogItem>> = _avatarCatalog.asStateFlow()

    val hasProfileAvatarAccess: StateFlow<Boolean> = memberAccessRepository.access
        .map { access -> access.entitlements.includes(CosmeticEntitlement.PROFILE_AVATARS) }
        .distinctUntilChanged()
        .stateIn(viewModelScope, SharingStarted.Eagerly, false)

    val hasProfileBackgroundAccess: StateFlow<Boolean> = memberAccessRepository.access
        .map { access -> access.entitlements.includes(CosmeticEntitlement.PROFILE_BACKGROUNDS) }
        .distinctUntilChanged()
        .stateIn(viewModelScope, SharingStarted.Eagerly, false)

    val profileBackgroundCatalog: StateFlow<List<ProfileBackgroundCatalogItem>> = combine(
        profileBackgroundRepository.catalog,
        hasProfileBackgroundAccess
    ) { catalog, hasAccess -> if (hasAccess) catalog else emptyList() }
        .stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    private val _isCreating = MutableStateFlow(false)
    val isCreating: StateFlow<Boolean> = _isCreating.asStateFlow()

    private val _isSaving = MutableStateFlow(false)
    val isSaving: StateFlow<Boolean> = _isSaving.asStateFlow()

    private val _isCopyingSettings = MutableStateFlow(false)
    val isCopyingSettings: StateFlow<Boolean> = _isCopyingSettings.asStateFlow()

    val profilePinEnabled: StateFlow<Map<Int, Boolean>> = profileLockStateDataStore.pinEnabled
        .stateIn(viewModelScope, SharingStarted.Eagerly, emptyMap())

    private val _isPinOperationInProgress = MutableStateFlow(false)
    val isPinOperationInProgress: StateFlow<Boolean> = _isPinOperationInProgress.asStateFlow()

    // Declared before init: the theme collector below can emit synchronously on
    // Main.immediate when the theme stores are already cached.
    private val _profileThemes = MutableStateFlow<Map<Int, com.nuvio.tv.domain.model.AppTheme>>(emptyMap())
    val profileThemes: StateFlow<Map<Int, com.nuvio.tv.domain.model.AppTheme>> = _profileThemes.asStateFlow()

    init {
        refreshProfilePinStates()
        viewModelScope.launch {
            hasProfileAvatarAccess.collectLatest { hasAccess ->
                loadAvatarCatalog(hasAccess)
            }
        }
        viewModelScope.launch {
            hasProfileBackgroundAccess.collectLatest { hasAccess ->
                if (hasAccess) {
                    profileBackgroundRepository.ensureLoaded()
                } else {
                    profileBackgroundRepository.invalidateCache()
                }
            }
        }
        viewModelScope.launch {
            profiles.flatMapLatest { profileList ->
                if (profileList.isEmpty()) {
                    flowOf(emptyMap())
                } else {
                    combine(
                        profileList.map { profile ->
                            themeDataStore.observeThemeForProfile(profile.id)
                                .map { theme -> profile.id to (theme ?: com.nuvio.tv.domain.model.AppTheme.EMERALD) }
                        }
                    ) { entries -> entries.toMap() }
                }
            }.collectLatest { themes ->
                _profileThemes.value = themes
            }
        }
    }

    fun loadAvatarCatalog() {
        viewModelScope.launch {
            loadAvatarCatalog(hasProfileAvatarAccess.value)
        }
    }

    private suspend fun loadAvatarCatalog(hasMemberAccess: Boolean) {
        try {
            _avatarCatalog.value = avatarRepository.getAvatarCatalog(hasMemberAccess)
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            Log.e("ProfileSelectionVM", "Failed to load avatar catalog", error)
        }
    }

    fun getAvatarImageUrl(avatarId: String?): String? {
        if (avatarId == null) return null
        return avatarRepository.getAvatarImageUrl(avatarId, _avatarCatalog.value)
    }

    fun loadProfileBackground(id: String) {
        if (hasProfileBackgroundAccess.value) profileBackgroundRepository.loadSelectedAndPreload(id)
    }

    fun preloadProfileBackgrounds() {
        if (hasProfileBackgroundAccess.value) profileBackgroundRepository.preloadImages()
    }

    var isSelectingProfile = false
        private set

    fun selectProfile(id: Int, onComplete: () -> Unit, onFailure: () -> Unit) {
        if (isSelectingProfile) return
        isSelectingProfile = true
        viewModelScope.launch {
            try {
                // Forbidden Video: kids profiles always get the main profile's current settings,
                // addons and debrid sign-ins (they can't open Settings themselves).
                val target = profileManager.profiles.value.firstOrNull { it.id == id }
                if (target != null && target.isKids) {
                    if (!target.usesPrimaryAddons || !target.usesPrimaryPlugins) {
                        profileManager.updateProfile(target.copy(usesPrimaryAddons = true, usesPrimaryPlugins = true))
                    }
                    runCatching {
                        profileSettingsSyncService.copyProfileSetup(
                            sourceProfileId = 1,
                            targetProfileId = id,
                            copyProviderCredentials = true
                        )
                    }
                }
                // Every profile always uses the main profile's API keys.
                profileSettingsSyncService.copyApiKeysFromPrimary(id)
                profileManager.setActiveProfile(id)
                onComplete()
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                Log.e("ProfileSelectionVM", "Failed to select profile", error)
                onFailure()
            } finally {
                isSelectingProfile = false
            }
        }
    }

    fun createProfile(
        name: String,
        avatarColorHex: String,
        avatarId: String? = null,
        copyFromProfileId: Int? = null,
        copyProviderCredentials: Boolean = false,
        kidsAge: Int? = null,
        onComplete: (CreateProfileResult) -> Unit = {}
    ) {
        if (_isCreating.value) return
        _isCreating.value = true
        viewModelScope.launch {
            // Forbidden Video: save the profile on this TV first (with a time limit, so the screen
            // can never get stuck on "Creating"), then copy the main profile's setup in the
            // background and save everything to the account.
            val result = try {
                val profile = kotlinx.coroutines.withTimeout(PROFILE_WRITE_TIMEOUT_MS) {
                    profileManager.createProfile(
                        name = name,
                        avatarColorHex = avatarColorHex,
                        usesPrimaryAddons = true,
                        usesPrimaryPlugins = true,
                        avatarId = avatarId,
                        kidsAge = kidsAge
                    )
                }
                if (profile != null) {
                    profileBackup.note("created profile ${profile.id} '${profile.name}' kidsAge=${profile.kidsAge}")
                    copyFromProfileId?.let { sourceProfileId ->
                        profileManager.launchBackground {
                            runCatching {
                                profileSettingsSyncService.copyProfileSetup(
                                    sourceProfileId = sourceProfileId,
                                    targetProfileId = profile.id,
                                    copyProviderCredentials = copyProviderCredentials
                                )
                            }.onFailure { Log.e("ProfileSelectionVM", "Copy setup failed", it) }
                            profileBackup.requestSync()
                        }
                    } ?: profileBackup.requestSync()
                    CreateProfileResult.Created(profile, null)
                } else {
                    val count = profileManager.profiles.value.size
                    val reason = if (count >= ProfileManager.MAX_PROFILES) {
                        "You already have ${ProfileManager.MAX_PROFILES} profiles"
                    } else {
                        "Couldn't save the profile"
                    }
                    profileBackup.note("create failed: $reason (count=$count)")
                    CreateProfileResult.Error(reason)
                }
            } catch (error: kotlinx.coroutines.TimeoutCancellationException) {
                profileBackup.note("create timed out")
                CreateProfileResult.Error("Saving the profile took too long. Try again.")
            } catch (error: CancellationException) {
                _isCreating.value = false
                throw error
            } catch (error: Exception) {
                Log.e("ProfileSelectionVM", "Failed to create profile", error)
                profileBackup.note("create error: ${error.javaClass.simpleName}: ${error.message}")
                CreateProfileResult.Error("Couldn't create the profile (${error.javaClass.simpleName})")
            } finally {
                _isCreating.value = false
            }
            onComplete(result)
        }
    }

    fun copyProfileSettings(
        sourceProfileId: Int,
        targetProfileId: Int,
        copyProviderCredentials: Boolean,
        onComplete: (Result<Unit>) -> Unit
    ) {
        if (_isCopyingSettings.value) return
        viewModelScope.launch {
            _isCopyingSettings.value = true
            val result = try {
                profileSettingsSyncService.copyProfileSetup(
                    sourceProfileId = sourceProfileId,
                    targetProfileId = targetProfileId,
                    copyProviderCredentials = copyProviderCredentials
                )
            } finally {
                _isCopyingSettings.value = false
            }
            onComplete(result)
        }
    }

    fun moveProfile(id: Int, delta: Int) {
        viewModelScope.launch {
            runCatching { kotlinx.coroutines.withTimeout(PROFILE_WRITE_TIMEOUT_MS) { profileManager.moveProfile(id, delta) } }
                .onFailure { profileBackup.note("move error: ${it.javaClass.simpleName}: ${it.message}") }
            profileBackup.requestSync()
        }
    }

    private val _profileError = MutableStateFlow<String?>(null)
    /** A message to show when saving a profile change failed. */
    val profileError: StateFlow<String?> = _profileError.asStateFlow()
    fun clearProfileError() { _profileError.value = null }

    fun updateProfile(profile: UserProfile) {
        // Forbidden Video: never ignore a save because an earlier one is still busy.
        viewModelScope.launch {
            _isSaving.value = true
            try {
                val saved = kotlinx.coroutines.withTimeout(PROFILE_WRITE_TIMEOUT_MS) {
                    profileManager.updateProfile(profile)
                }
                profileBackup.note("updated profile ${profile.id} '${profile.name}' saved=$saved")
                if (!saved) _profileError.value = "Couldn't find that profile to save it"
                profileBackup.requestSync()
            } catch (error: CancellationException) {
                if (error is kotlinx.coroutines.TimeoutCancellationException) {
                    profileBackup.note("update timed out")
                    _profileError.value = "Saving the profile took too long. Try again."
                } else throw error
            } catch (error: Exception) {
                Log.e("ProfileSelectionVM", "Failed to update profile", error)
                profileBackup.note("update error: ${error.javaClass.simpleName}: ${error.message}")
                _profileError.value = "Couldn't save the profile (${error.javaClass.simpleName})"
            } finally {
                _isSaving.value = false
            }
        }
    }

    fun deleteProfile(id: Int) {
        viewModelScope.launch {
            runCatching { profileManager.deleteProfile(id) }
                .onFailure { profileBackup.note("delete error: ${it.javaClass.simpleName}: ${it.message}") }
            profileBackup.requestSync()
        }
    }

    fun refreshProfilePinStates() {
        viewModelScope.launch {
            var attempt = 0
            while (attempt < 4) {
                val result = profileSyncService.pullProfileLockStates()
                if (result.isSuccess) {
                    profileLockStateDataStore.replaceAll(result.getOrNull().orEmpty())
                    return@launch
                }
                Log.e(
                    "ProfileSelectionVM",
                    "Failed to refresh profile PIN states (attempt=$attempt)",
                    result.exceptionOrNull()
                )
                attempt++
                delay(2000L * attempt)
            }
        }
    }

    fun isProfilePinEnabled(profileId: Int): Boolean {
        return profilePinEnabled.value[profileId] == true
    }

    fun setProfilePin(
        profileId: Int,
        pin: String,
        currentPin: String? = null,
        onComplete: (SetProfilePinResult) -> Unit
    ) {
        if (_isPinOperationInProgress.value) return
        viewModelScope.launch {
            _isPinOperationInProgress.value = true
            val result = profileSyncService.setProfilePin(profileId, pin, currentPin)
            // Server reporting CurrentPinRequired means a PIN exists remotely —
            // reconcile local cache so we never forget it again.
            if (result is SetProfilePinResult.Success || result is SetProfilePinResult.CurrentPinRequired) {
                profileLockStateDataStore.setPinEnabled(profileId, true)
            }
            _isPinOperationInProgress.value = false
            onComplete(result)
        }
    }

    fun clearProfilePin(profileId: Int, currentPin: String? = null, onComplete: (Boolean) -> Unit) {
        if (_isPinOperationInProgress.value) return
        viewModelScope.launch {
            _isPinOperationInProgress.value = true
            val success = profileSyncService.clearProfilePin(profileId, currentPin).isSuccess
            if (success) {
                profileLockStateDataStore.setPinEnabled(profileId, false)
            }
            _isPinOperationInProgress.value = false
            onComplete(success)
        }
    }

    /**
     * "Forgot PIN? → Reset": sign out. The profile's PIN is cleared only after the account signs
     * back in (so choosing "Not now" on the sign-in screen doesn't get past the PIN).
     */
    fun resetPinBySigningOut(profileId: Int) {
        localPins.resetAfterNextSignIn(profileId)
        forbiddenAccount.signOut()
    }

    fun verifyProfilePin(profileId: Int, pin: String, onComplete: (Result<SupabaseProfilePinVerifyResult>) -> Unit) {
        if (_isPinOperationInProgress.value) return
        viewModelScope.launch {
            _isPinOperationInProgress.value = true
            val result = profileSyncService.verifyProfilePin(profileId, pin)
            _isPinOperationInProgress.value = false
            onComplete(result)
        }
    }
}

private const val PROFILE_WRITE_TIMEOUT_MS = 10_000L
