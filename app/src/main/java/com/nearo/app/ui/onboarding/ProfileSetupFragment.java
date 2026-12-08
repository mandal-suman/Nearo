package com.nearo.app.ui.onboarding;

import android.os.Bundle;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageButton;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.fragment.app.Fragment;
import androidx.lifecycle.ViewModelProvider;
import androidx.navigation.fragment.NavHostFragment;

import com.nearo.app.AppContainer;
import com.nearo.app.NearoApp;
import com.nearo.app.R;
import com.nearo.app.databinding.FragmentProfileSetupBinding;
import com.nearo.app.util.ErrorCode;
import com.nearo.app.util.Sanitizer;

/**
 * Local profile creation screen ({@code uiux.md} §10.2, §13.1).
 * Preserves entered draft fields in {@link OnboardingViewModel} across back navigation.
 */
public class ProfileSetupFragment extends Fragment {

    public static final String ARG_EDIT_MODE = "arg_edit_mode";

    @Nullable
    private FragmentProfileSetupBinding binding;
    private OnboardingViewModel viewModel;
    private ImageButton[] avatarButtons;
    private int selectedAvatarId = 0;
    private boolean editMode = false;

    @Nullable
    @Override
    public View onCreateView(
            @NonNull LayoutInflater inflater,
            @Nullable ViewGroup container,
            @Nullable Bundle savedInstanceState) {
        binding = FragmentProfileSetupBinding.inflate(inflater, container, false);
        return binding.getRoot();
    }

    @Override
    public void onViewCreated(@NonNull View view, @Nullable Bundle savedInstanceState) {
        super.onViewCreated(view, savedInstanceState);
        if (binding == null) {
            return;
        }

        AppContainer container = ((NearoApp) requireActivity().getApplication()).getContainer();
        viewModel = new ViewModelProvider(
                requireActivity(),
                new OnboardingViewModel.Factory(
                        container.getProfileRepository(),
                        container.getExecutors()))
                .get(OnboardingViewModel.class);

        editMode = getArguments() != null && getArguments().getBoolean(ARG_EDIT_MODE, false);
        if (editMode) {
            binding.toolbar.setTitle(R.string.settings_edit_profile_title);
            binding.btnSaveProfile.setText(R.string.action_save_changes);
            if (savedInstanceState == null) {
                viewModel.syncDraftFromSavedProfile();
            }
        }

        binding.toolbar.setNavigationOnClickListener(v ->
                NavHostFragment.findNavController(this).navigateUp());

        avatarButtons = new ImageButton[]{
                binding.avatar0,
                binding.avatar1,
                binding.avatar2,
                binding.avatar3,
                binding.avatar4,
                binding.avatar5
        };

        restoreDraft();
        wireAvatarPicker();
        wireInputs();
        observeViewModel();
    }

    private void restoreDraft() {
        if (binding == null) {
            return;
        }
        binding.displayNameInput.setText(viewModel.getDraftDisplayName());
        binding.bioInput.setText(viewModel.getDraftBio());
        selectAvatar(viewModel.getDraftAvatarId());
    }

    private void wireAvatarPicker() {
        for (int i = 0; i < avatarButtons.length; i++) {
            final int id = i;
            avatarButtons[i].setOnClickListener(v -> selectAvatar(id));
        }
    }

    private void selectAvatar(int avatarId) {
        int clamped = (avatarId >= 0 && avatarId < avatarButtons.length) ? avatarId : 0;
        selectedAvatarId = clamped;
        viewModel.setDraftAvatarId(clamped);
        for (int i = 0; i < avatarButtons.length; i++) {
            avatarButtons[i].setSelected(i == clamped);
        }
    }

    private void wireInputs() {
        if (binding == null) {
            return;
        }
        binding.displayNameInput.addTextChangedListener(new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {
            }

            @Override
            public void onTextChanged(CharSequence s, int start, int before, int count) {
                viewModel.setDraftDisplayName(s != null ? s.toString() : "");
                if (binding != null) {
                    binding.displayNameLayout.setError(null);
                    binding.profileErrorText.setVisibility(View.GONE);
                }
            }

            @Override
            public void afterTextChanged(Editable s) {
            }
        });

        binding.bioInput.addTextChangedListener(new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {
            }

            @Override
            public void onTextChanged(CharSequence s, int start, int before, int count) {
                viewModel.setDraftBio(s != null ? s.toString() : "");
            }

            @Override
            public void afterTextChanged(Editable s) {
            }
        });

        binding.btnSaveProfile.setOnClickListener(v -> submitProfile());
    }

    private void submitProfile() {
        if (binding == null) {
            return;
        }
        String rawName = binding.displayNameInput.getText() != null
                ? binding.displayNameInput.getText().toString()
                : "";
        String rawBio = binding.bioInput.getText() != null
                ? binding.bioInput.getText().toString()
                : "";

        String sanitizedName = Sanitizer.sanitizeDisplayName(rawName);
        if (sanitizedName.isEmpty()) {
            binding.displayNameLayout.setError(getString(R.string.profile_error_name_required));
            return;
        }
        binding.displayNameLayout.setError(null);
        viewModel.saveProfile(sanitizedName, selectedAvatarId, rawBio);
    }

    private void observeViewModel() {
        viewModel.getSaving().observe(getViewLifecycleOwner(), saving -> {
            if (binding != null) {
                boolean isSaving = Boolean.TRUE.equals(saving);
                binding.btnSaveProfile.setEnabled(!isSaving);
            }
        });

        viewModel.getSaveResult().observe(getViewLifecycleOwner(), outcome -> {
            if (outcome == null || binding == null) {
                return;
            }
            if (outcome.isSuccess()) {
                viewModel.clearSaveResult();
                if (editMode) {
                    AppContainer container = ((NearoApp) requireActivity().getApplication())
                            .getContainer();
                    container.getSessionManager().broadcastLocalProfile();
                    viewModel.loadHomeSummary();
                    NavHostFragment.findNavController(this).navigateUp();
                } else {
                    NavHostFragment.findNavController(this)
                            .navigate(R.id.action_profileSetup_to_permissions);
                }
            } else if (outcome.getError() == ErrorCode.INVALID_INPUT) {
                binding.displayNameLayout.setError(getString(R.string.profile_error_name_required));
            } else {
                binding.profileErrorText.setText(R.string.profile_error_save_failed);
                binding.profileErrorText.setVisibility(View.VISIBLE);
            }
        });
    }

    @Override
    public void onDestroyView() {
        avatarButtons = null;
        binding = null;
        super.onDestroyView();
    }
}
