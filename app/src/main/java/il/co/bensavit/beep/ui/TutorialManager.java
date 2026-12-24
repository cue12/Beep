package il.co.bensavit.beep.ui;

import android.app.Activity;
import android.util.TypedValue;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewTreeObserver;

import androidx.annotation.NonNull;
import androidx.core.content.ContextCompat;
import androidx.core.graphics.ColorUtils;
import androidx.fragment.app.DialogFragment;
import androidx.fragment.app.Fragment;
import androidx.fragment.app.FragmentActivity;
import androidx.fragment.app.FragmentManager;

import static com.google.android.material.R.attr.colorOnSurfaceInverse;
import static com.google.android.material.R.attr.colorPrimaryContainer;
import static com.google.android.material.R.attr.colorSurfaceInverse;

import com.google.android.material.color.MaterialColors;

import java.util.List;

import il.co.bensavit.beep.R;
import il.co.bensavit.beep.SettingsViewModel;
import il.co.bensavit.beep.databinding.ActivityMainBinding;
import uk.co.samuelwall.materialtaptargetprompt.MaterialTapTargetPrompt;
import uk.co.samuelwall.materialtaptargetprompt.MaterialTapTargetSequence;

/**
 * Manages the interactive onboarding tutorial sequence using MaterialTapTargetSequence.
 *
 * <p><b>Architecture Metadata:</b></p>
 * <ul>
 *   <li><b>Threading Model:</b> Main Thread (UI Thread)</li>
 *   <li><b>Singleton / Scope:</b> Not a Singleton (Controller helper)</li>
 *   <li><b>Architectural Role:</b> Presentation View / Tap Target Prompt Sequence Controller</li>
 *   <li><b>Statefulness:</b> Stateful (Manages sequence state and listeners)</li>
 * </ul>
 */
public class TutorialManager {

    private static final int SECONDARY_TEXT_ALPHA = 178;

    public interface TutorialListener {
        void onTutorialCompleted();
        void onTutorialSkipped();
        default void onSetupDownloadRequested(@NonNull String modelName) {}
    }

    public static MaterialTapTargetSequence showTutorialPrompt(
            Activity activity,
            ActivityMainBinding binding,
            SettingsViewModel viewModel,
            Runnable showTutorialRunnable,
            TutorialListener listener
    ) {
        if (activity == null || activity.isFinishing() || activity.isDestroyed() || binding == null) {
            return null;
        }

        if (viewModel.isTutorialShown()) {
            return null;
        }

        if (binding.outputCard.getWidth() <= 0) {
            binding.toolbar.removeCallbacks(showTutorialRunnable);
            binding.toolbar.postDelayed(showTutorialRunnable, 200);
            return null;
        }

        if (isAnyDialogShowing(activity)) {
            registerDialogDismissCallback(activity, binding, showTutorialRunnable);
            return null;
        }

        MaterialTapTargetSequence sequence = new MaterialTapTargetSequence();
        final boolean[] tutorialSkipped = new boolean[]{false};

        Runnable onSkipped = () -> {
            if (!tutorialSkipped[0]) {
                tutorialSkipped[0] = true;
                viewModel.setTutorialShown(true);
                sequence.dismiss();
                if (listener != null) {
                    listener.onTutorialSkipped();
                }
            }
        };

        // 0. Bare State Setup (Download Large Model in background)
        if (viewModel != null && viewModel.isBareState()) {
            final boolean[] downloadTriggered = new boolean[]{false};
            Runnable onSetupTapped = () -> {
                if (!downloadTriggered[0]) {
                    downloadTriggered[0] = true;
                    if (listener != null) {
                        listener.onSetupDownloadRequested("ggml-large.bin");
                    }
                }
            };
            sequence.addPrompt(createSetupTutorialPrompt(activity, binding.toolbar,
                    activity.getString(R.string.tutorial_setup_title), activity.getString(R.string.tutorial_setup_desc), onSkipped, onSetupTapped));
        }

        // 1. Welcome & How to use (WhatsApp focus)
        sequence.addPrompt(createTutorialPrompt(activity, binding.outputCard,
                activity.getString(R.string.tutorial_welcome_title), activity.getString(R.string.tutorial_welcome_desc), onSkipped));

        // 2. Mode Toggle
        sequence.addPrompt(createTutorialPrompt(activity, binding.toolbar,
                activity.getString(R.string.tutorial_mode_title), activity.getString(R.string.tutorial_mode_desc), onSkipped));

        // 3. Model Selection
        sequence.addPrompt(createTutorialPrompt(activity, binding.toolbar,
                activity.getString(R.string.tutorial_model_title), activity.getString(R.string.tutorial_model_desc), onSkipped));

        // 4. Audio Language Selection
        sequence.addPrompt(createTutorialPrompt(activity, binding.toolbar,
                activity.getString(R.string.tutorial_language_title), activity.getString(R.string.tutorial_language_desc), onSkipped));

        // 5. History
        sequence.addPrompt(createTutorialPrompt(activity, binding.buttonHistory,
                activity.getString(R.string.tutorial_history_title), activity.getString(R.string.tutorial_history_desc), onSkipped));

        // 6. Copying & Managing Tasks
        View firstChild = binding.recyclerViewTasks.getChildCount() > 0 ? binding.recyclerViewTasks.getChildAt(0) : null;
        View taskTarget = (firstChild != null && firstChild.getWidth() > 0 && firstChild.getHeight() > 0 && firstChild.isAttachedToWindow())
                ? firstChild
                : binding.outputCard;
        sequence.addPrompt(createTutorialPrompt(activity, taskTarget,
                activity.getString(R.string.tutorial_tasks_title), activity.getString(R.string.tutorial_tasks_desc), onSkipped));

        // 7. Minimize / Expand Tasks
        sequence.addPrompt(createTutorialPrompt(activity, binding.buttonToggleAllTasks,
                activity.getString(R.string.tutorial_toggle_tasks_title), activity.getString(R.string.tutorial_toggle_tasks_desc), onSkipped));

        // 8. Sort Tasks
        sequence.addPrompt(createTutorialPrompt(activity, binding.buttonSortTasks,
                activity.getString(R.string.tutorial_sort_title), activity.getString(R.string.tutorial_sort_desc), onSkipped));

        // 9. Menu Options
        sequence.addPrompt(createTutorialPrompt(activity, binding.toolbar,
                activity.getString(R.string.tutorial_options_title), activity.getString(R.string.tutorial_options_desc), onSkipped));

        // 10. Clear
        sequence.addPrompt(createTutorialPrompt(activity, binding.buttonClear,
                activity.getString(R.string.tutorial_clear_title), activity.getString(R.string.tutorial_clear_desc), onSkipped));

        sequence.setSequenceCompleteListener(() -> {
            if (!tutorialSkipped[0]) {
                viewModel.setTutorialShown(true);
                if (listener != null) {
                    listener.onTutorialCompleted();
                }
            }
        });

        sequence.show();
        return sequence;
    }

    public static boolean isAnyDialogShowing(Activity activity) {
        if (activity == null || activity.isFinishing() || activity.isDestroyed()) {
            return false;
        }

        if (activity instanceof FragmentActivity) {
            FragmentManager fm = ((FragmentActivity) activity).getSupportFragmentManager();
            if (isAnyDialogShowingInManager(fm)) {
                return true;
            }
        }

        return !activity.hasWindowFocus();
    }

    private static boolean isAnyDialogShowingInManager(FragmentManager fm) {
        if (fm == null) return false;
        List<Fragment> fragments = fm.getFragments();
        for (Fragment fragment : fragments) {
            if (fragment == null) {
                continue;
            }
            if (fragment instanceof DialogFragment && fragment.isAdded()) {
                DialogFragment df = (DialogFragment) fragment;
                if (df.getDialog() != null && df.getDialog().isShowing()) {
                    return true;
                }
            }
            if (fragment.isAdded() && isAnyDialogShowingInManager(fragment.getChildFragmentManager())) {
                return true;
            }
        }
        return false;
    }

    private static void registerDialogDismissCallback(
            Activity activity,
            ActivityMainBinding binding,
            Runnable showTutorialRunnable
    ) {
        if (activity == null || binding == null || showTutorialRunnable == null) {
            return;
        }

        binding.toolbar.removeCallbacks(showTutorialRunnable);

        Object oldTag = binding.toolbar.getTag(R.id.tag_tutorial_dismiss_cleanup);
        if (oldTag instanceof Runnable) {
            ((Runnable) oldTag).run();
        }

        final boolean[] triggered = new boolean[]{false};
        final FragmentManager.FragmentLifecycleCallbacks[] fragmentCallbacksRef =
                new FragmentManager.FragmentLifecycleCallbacks[1];
        final ViewTreeObserver.OnWindowFocusChangeListener[] focusListenerRef =
                new ViewTreeObserver.OnWindowFocusChangeListener[1];
        final ViewTreeObserver[] registeredVtoRef = new ViewTreeObserver[1];
        final View.OnAttachStateChangeListener[] attachListenerRef =
                new View.OnAttachStateChangeListener[1];

        Runnable cleanup = () -> {
            if (triggered[0]) {
                return;
            }
            triggered[0] = true;

            binding.toolbar.setTag(R.id.tag_tutorial_dismiss_cleanup, null);

            if (activity instanceof FragmentActivity && fragmentCallbacksRef[0] != null) {
                FragmentManager fm = ((FragmentActivity) activity).getSupportFragmentManager();
                fm.unregisterFragmentLifecycleCallbacks(fragmentCallbacksRef[0]);
                fragmentCallbacksRef[0] = null;
            }

            if (focusListenerRef[0] != null) {
                if (registeredVtoRef[0] != null && registeredVtoRef[0].isAlive()) {
                    registeredVtoRef[0].removeOnWindowFocusChangeListener(focusListenerRef[0]);
                }
                ViewTreeObserver currentToolbarVto = binding.toolbar.getViewTreeObserver();
                if (currentToolbarVto != null && currentToolbarVto != registeredVtoRef[0] && currentToolbarVto.isAlive()) {
                    currentToolbarVto.removeOnWindowFocusChangeListener(focusListenerRef[0]);
                }
                focusListenerRef[0] = null;
                registeredVtoRef[0] = null;
            }

            if (attachListenerRef[0] != null) {
                binding.toolbar.removeOnAttachStateChangeListener(attachListenerRef[0]);
                attachListenerRef[0] = null;
            }

            binding.toolbar.removeCallbacks(showTutorialRunnable);
        };

        Runnable cleanupAndTrigger = () -> {
            if (triggered[0]) {
                return;
            }
            cleanup.run();

            if (activity.isFinishing() || activity.isDestroyed()) {
                return;
            }

            binding.toolbar.post(showTutorialRunnable);
        };

        binding.toolbar.setTag(R.id.tag_tutorial_dismiss_cleanup, cleanup);

        if (activity instanceof FragmentActivity) {
            FragmentManager fm = ((FragmentActivity) activity).getSupportFragmentManager();
            fragmentCallbacksRef[0] = new FragmentManager.FragmentLifecycleCallbacks() {
                @Override
                public void onFragmentDestroyed(@NonNull FragmentManager fm, @NonNull Fragment f) {
                    if (f instanceof DialogFragment) {
                        cleanupAndTrigger.run();
                    }
                }
            };
            fm.registerFragmentLifecycleCallbacks(fragmentCallbacksRef[0], true);
        }

        ViewTreeObserver currentVto = binding.toolbar.getViewTreeObserver();
        if (currentVto != null && currentVto.isAlive()) {
            focusListenerRef[0] = new ViewTreeObserver.OnWindowFocusChangeListener() {
                @Override
                public void onWindowFocusChanged(boolean hasFocus) {
                    if (hasFocus) {
                        cleanupAndTrigger.run();
                    }
                }
            };
            currentVto.addOnWindowFocusChangeListener(focusListenerRef[0]);
            registeredVtoRef[0] = currentVto;
        }

        attachListenerRef[0] = new View.OnAttachStateChangeListener() {
            @Override
            public void onViewAttachedToWindow(@NonNull View v) {}

            @Override
            public void onViewDetachedFromWindow(@NonNull View v) {
                cleanup.run();
            }
        };
        binding.toolbar.addOnAttachStateChangeListener(attachListenerRef[0]);
    }

    public static View findActivePromptView(Activity activity) {
        if (activity == null) return null;
        View decorView = activity.getWindow().getDecorView();
        if (decorView instanceof ViewGroup) {
            ViewGroup root = (ViewGroup) decorView;
            for (int i = root.getChildCount() - 1; i >= 0; i--) {
                View child = root.getChildAt(i);
                if (child.getId() == uk.co.samuelwall.materialtaptargetprompt.R.id.material_target_prompt_view) {
                    return child;
                }
            }
        }
        return activity.findViewById(uk.co.samuelwall.materialtaptargetprompt.R.id.material_target_prompt_view);
    }

    private static MaterialTapTargetPrompt.Builder createTutorialPrompt(
            Activity activity,
            View target,
            String title,
            String desc,
            Runnable onSkipped
    ) {
        int backgroundColor = MaterialColors.getColor(
                activity,
                colorSurfaceInverse,
                ContextCompat.getColor(activity, R.color.background_dark)
        );
        int focalColor = MaterialColors.getColor(
                activity,
                colorPrimaryContainer,
                ContextCompat.getColor(activity, R.color.primary_container_dark)
        );
        int primaryTextColor = MaterialColors.getColor(
                activity,
                colorOnSurfaceInverse,
                ContextCompat.getColor(activity, R.color.on_surface_dark)
        );
        int secondaryTextColor = MaterialColors.getColor(
                activity,
                colorOnSurfaceInverse,
                primaryTextColor
        );
        secondaryTextColor = ColorUtils.setAlphaComponent(secondaryTextColor, SECONDARY_TEXT_ALPHA);

        return new MaterialTapTargetPrompt.Builder(activity)
                .setTarget(target)
                .setPrimaryText(title)
                .setSecondaryText(desc)
                .setBackgroundColour(backgroundColor)
                .setFocalColour(focalColor)
                .setPrimaryTextColour(primaryTextColor)
                .setSecondaryTextColour(secondaryTextColor)
                .setCaptureTouchEventOnFocal(true)
                .setCaptureTouchEventOutsidePrompt(true)
                .setPromptStateChangeListener((prompt, state) -> {
                    if (state == MaterialTapTargetPrompt.STATE_REVEALING || state == MaterialTapTargetPrompt.STATE_REVEALED) {
                        View promptView = findActivePromptView(activity);
                        if (promptView != null) {
                            float elevationPx = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, 24f, activity.getResources().getDisplayMetrics());
                            promptView.setElevation(elevationPx);
                            promptView.bringToFront();
                        }
                    }
                    if (state == MaterialTapTargetPrompt.STATE_NON_FOCAL_PRESSED || state == MaterialTapTargetPrompt.STATE_BACK_BUTTON_PRESSED) {
                        if (onSkipped != null) {
                            onSkipped.run();
                        }
                    }
                });
    }

    private static MaterialTapTargetPrompt.Builder createSetupTutorialPrompt(
            Activity activity,
            View target,
            String title,
            String desc,
            Runnable onSkipped,
            Runnable onTargetTapped
    ) {
        int backgroundColor = MaterialColors.getColor(
                activity,
                colorSurfaceInverse,
                ContextCompat.getColor(activity, R.color.background_dark)
        );
        int focalColor = MaterialColors.getColor(
                activity,
                colorPrimaryContainer,
                ContextCompat.getColor(activity, R.color.primary_container_dark)
        );
        int primaryTextColor = MaterialColors.getColor(
                activity,
                colorOnSurfaceInverse,
                ContextCompat.getColor(activity, R.color.on_surface_dark)
        );
        int secondaryTextColor = MaterialColors.getColor(
                activity,
                colorOnSurfaceInverse,
                primaryTextColor
        );
        secondaryTextColor = ColorUtils.setAlphaComponent(secondaryTextColor, SECONDARY_TEXT_ALPHA);

        return new MaterialTapTargetPrompt.Builder(activity)
                .setTarget(target)
                .setPrimaryText(title)
                .setSecondaryText(desc)
                .setBackgroundColour(backgroundColor)
                .setFocalColour(focalColor)
                .setPrimaryTextColour(primaryTextColor)
                .setSecondaryTextColour(secondaryTextColor)
                .setCaptureTouchEventOnFocal(true)
                .setCaptureTouchEventOutsidePrompt(true)
                .setPromptStateChangeListener((prompt, state) -> {
                    if (state == MaterialTapTargetPrompt.STATE_REVEALING || state == MaterialTapTargetPrompt.STATE_REVEALED) {
                        View promptView = findActivePromptView(activity);
                        if (promptView != null) {
                            float elevationPx = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, 24f, activity.getResources().getDisplayMetrics());
                            promptView.setElevation(elevationPx);
                            promptView.bringToFront();
                        }
                    }
                    if (state == MaterialTapTargetPrompt.STATE_FOCAL_PRESSED) {
                        if (onTargetTapped != null) {
                            onTargetTapped.run();
                        }
                    }
                    if (state == MaterialTapTargetPrompt.STATE_NON_FOCAL_PRESSED || state == MaterialTapTargetPrompt.STATE_BACK_BUTTON_PRESSED) {
                        if (onSkipped != null) {
                            onSkipped.run();
                        }
                    }
                });
    }
}
