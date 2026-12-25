package il.co.bensavit.beep.ui.anim;

import android.animation.ArgbEvaluator;
import android.animation.ValueAnimator;
import android.view.View;

import java.util.Objects;

/**
 * Controller for animating canvas backdrop colors dynamically.
 *
 * <p><b>Architecture Metadata:</b></p>
 * <ul>
 *   <li><b>Threading Model:</b> Main Thread (UI Thread) - Driven by ValueAnimator on Main Looper</li>
 *   <li><b>Singleton / Scope:</b> Not a Singleton (Animator controller instance)</li>
 *   <li><b>Architectural Role:</b> Presentation View / Visual Animator Controller</li>
 *   <li><b>Statefulness:</b> Stateful (Manages ValueAnimator instance and color palettes)</li>
 * </ul>
 */
public class BackgroundAnimator {
    private static final long ANIMATION_DURATION_MS = 2000L; // Faster cycle for "flicker"
    private static final ArgbEvaluator ARGB_EVALUATOR = new ArgbEvaluator();

    // Neutral, eye-friendly dark canvas palette for full-screen backdrop
    private static final int[] NEUTRAL_BASE_COLORS = {0xFF15141C, 0xFF1B1A24, 0xFF22202E};
    private static final int[] NEUTRAL_FLICK_COLORS = {0xFF181720, 0xFF201E2B, 0xFF282536};

    // Mode-specific accent colors for focused UI element highlights & shimmer
    public static final int COLOR_ACCENT_GEMINI = 0xCC4364F7;  // Gemini Blue Accent
    public static final int COLOR_ACCENT_WHISPER = 0xCC9C27B0; // Whisper Purple Accent

    private ValueAnimator animator;
    private BackdropDrawable backdropDrawable;
    private final int[] animatedColors = new int[3];

    /**
     * Gets the mode accent highlight color based on active mode selection.
     */
    public static int getModeAccentColor(Boolean isGeminiSelected) {
        return Boolean.TRUE.equals(isGeminiSelected) ? COLOR_ACCENT_GEMINI : COLOR_ACCENT_WHISPER;
    }

    /**
     * Starts the background flicker animation.
     *
     * @param root The root view whose background will be animated.
     */
    public void start(View root) {
        if (root == null) return;
        ensureBackdropDrawable(root);

        if (animator != null && animator.isRunning()) {
            return;
        }

        if (animator != null) {
            animator.cancel();
        }

        final int[] baseColors = getBaseColors();
        final int[] flickColors = getFlickColors();

        animator = ValueAnimator.ofFloat(0f, 1f);
        animator.setDuration(ANIMATION_DURATION_MS);
        animator.setRepeatCount(ValueAnimator.INFINITE);
        animator.setRepeatMode(ValueAnimator.REVERSE);

        animator.addUpdateListener(animation -> {
            float fraction = (float) animation.getAnimatedValue();

            // Animate colors between base and flick states to simulate flickering
            for (int i = 0; i < animatedColors.length; i++) {
                animatedColors[i] = (int) ARGB_EVALUATOR.evaluate(fraction, baseColors[i], flickColors[i]);
            }

            if (backdropDrawable != null) {
                backdropDrawable.setColors(animatedColors);
            }
            ShimmerDrawable.setGlobalProgress(fraction);
        });
        animator.start();
    }

    /**
     * Starts the background flicker animation.
     *
     * @param root               The root view whose background will be animated.
     * @param isGeminiSelected   Unused mode flag (retained for backward compatibility).
     */
    public void start(View root, Boolean isGeminiSelected) {
        start(root);
    }

    /**
     * Pauses the animation and sets the backdrop to the stable base colors.
     *
     * @param root The root view whose background will be animated.
     */
    public void pause(View root) {
        cancelAnimator();
        if (root == null) return;
        ensureBackdropDrawable(root);

        final int[] baseColors = getBaseColors();
        if (backdropDrawable != null) {
            backdropDrawable.setColors(baseColors);
        }
        ShimmerDrawable.setGlobalProgress(0f);
    }

    /**
     * Pauses the animation and sets the backdrop to the stable base colors.
     *
     * @param root               The root view whose background will be animated.
     * @param isGeminiSelected   Unused mode flag (retained for backward compatibility).
     */
    public void pause(View root, Boolean isGeminiSelected) {
        pause(root);
    }

    /**
     * Stops the animation completely.
     */
    public void stop() {
        cancelAnimator();
        if (backdropDrawable != null) {
            backdropDrawable.setColors(backdropDrawable.getCurrentColors());
        }
        ShimmerDrawable.setGlobalProgress(0f);
    }

    private void cancelAnimator() {
        if (animator != null) {
            animator.cancel();
            animator = null;
        }
    }

    private void ensureBackdropDrawable(View root) {
        if (backdropDrawable == null || !Objects.equals(root.getBackground(), backdropDrawable)) {
            backdropDrawable = new BackdropDrawable();
            root.setBackground(backdropDrawable);
        }
    }

    private int[] getBaseColors() {
        return NEUTRAL_BASE_COLORS;
    }

    private int[] getFlickColors() {
        return NEUTRAL_FLICK_COLORS;
    }
}