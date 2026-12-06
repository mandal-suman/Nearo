package com.nearo.app;

import android.os.Bundle;

import androidx.appcompat.app.AppCompatActivity;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.lifecycle.ViewModelProvider;
import androidx.navigation.NavController;
import androidx.navigation.fragment.NavHostFragment;

import com.nearo.app.databinding.ActivityMainBinding;
import com.nearo.app.ui.onboarding.OnboardingViewModel;

/**
 * Single Activity hosting the Navigation Component graph.
 * Routes immediately past onboarding when a local profile/identity already exists.
 */
public class MainActivity extends AppCompatActivity {

    private ActivityMainBinding binding;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        WindowCompat.enableEdgeToEdge(getWindow());
        binding = ActivityMainBinding.inflate(getLayoutInflater());
        setContentView(binding.getRoot());

        ViewCompat.setOnApplyWindowInsetsListener(binding.navHostFragment, (v, insets) -> {
            Insets systemBars = insets.getInsets(WindowInsetsCompat.Type.systemBars());
            Insets ime = insets.getInsets(WindowInsetsCompat.Type.ime());
            int bottom = Math.max(systemBars.bottom, ime.bottom);
            v.setPadding(systemBars.left, systemBars.top, systemBars.right, bottom);
            return insets;
        });

        AppContainer container = ((NearoApp) getApplication()).getContainer();
        OnboardingViewModel vm = new ViewModelProvider(
                this,
                new OnboardingViewModel.Factory(
                        container.getProfileRepository(),
                        container.getExecutors()))
                .get(OnboardingViewModel.class);

        if (savedInstanceState == null && vm.isOnboardingCompleted()) {
            NavHostFragment host = (NavHostFragment) getSupportFragmentManager()
                    .findFragmentById(R.id.nav_host_fragment);
            if (host != null) {
                NavController nav = host.getNavController();
                nav.navigate(R.id.action_welcome_to_homePlaceholder);
            }
        }
    }
}
