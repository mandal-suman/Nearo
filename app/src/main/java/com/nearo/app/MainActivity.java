package com.nearo.app;

import android.os.Bundle;
import android.view.View;

import androidx.appcompat.app.AppCompatActivity;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.lifecycle.ViewModelProvider;
import androidx.navigation.NavController;
import androidx.navigation.fragment.NavHostFragment;
import androidx.navigation.ui.NavigationUI;

import com.nearo.app.databinding.ActivityMainBinding;
import com.nearo.app.ui.onboarding.OnboardingViewModel;

/**
 * Single Activity hosting the Navigation Component graph and top-level 3-tab shell
 * ({@code Nearby}, {@code Chats}, {@code Connections}) per {@code uiux.md} §9.1.
 */
public class MainActivity extends AppCompatActivity {

    private ActivityMainBinding binding;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        WindowCompat.enableEdgeToEdge(getWindow());
        binding = ActivityMainBinding.inflate(getLayoutInflater());
        setContentView(binding.getRoot());

        ViewCompat.setOnApplyWindowInsetsListener(binding.mainRoot, (v, insets) -> {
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

        NavHostFragment host = (NavHostFragment) getSupportFragmentManager()
                .findFragmentById(R.id.nav_host_fragment);
        if (host == null) {
            return;
        }
        NavController nav = host.getNavController();

        NavigationUI.setupWithNavController(binding.bottomNav, nav);
        binding.topAppBar.setOnMenuItemClickListener(item -> {
            if (item.getItemId() == R.id.action_open_settings) {
                nav.navigate(R.id.action_global_settings);
                return true;
            }
            return false;
        });

        nav.addOnDestinationChangedListener((controller, destination, arguments) -> {
            int id = destination.getId();
            boolean isTopLevel = id == R.id.discoveryFragment
                    || id == R.id.chatsFragment
                    || id == R.id.connectionsFragment;
            binding.topAppBar.setVisibility(isTopLevel ? View.VISIBLE : View.GONE);
            binding.bottomNav.setVisibility(isTopLevel ? View.VISIBLE : View.GONE);
            if (isTopLevel && destination.getLabel() != null) {
                binding.topAppBar.setTitle(destination.getLabel());
            }
        });

        if (savedInstanceState == null && vm.isOnboardingCompleted()) {
            nav.navigate(R.id.action_welcome_to_discovery);
        }
    }
}
