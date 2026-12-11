package com.micaftic.morpher.api;

/**
 * Stable third-party extension surface of Sparkle's Morpher.
 *
 * <p>Everything in this package is part of the public contract: it is compiled against by compatibility
 * mods that must keep working across Sparkle's Morpher patch releases. Additive changes only — methods and
 * types here are never removed or re-signatured without a bump of {@link SpmApi#API_VERSION}.</p>
 *
 * <h2>What an extension can do</h2>
 * <ul>
 *   <li>{@link SpmApi#registerArmProvider(FirstPersonArmProvider)} — drive (or veto) SPM's first-person
 *       arm. This is the hook a first-person-animation mod implements instead of fighting SPM over the arm.</li>
 *   <li>{@link SpmApi#registerMolangVariable(String, java.util.function.DoubleSupplier)} /
 *       {@link SpmApi#registerMolangFunction(String, java.util.function.DoubleUnaryOperator)} — publish
 *       state to model packs as {@code ext.<yourmod>.<name>}.</li>
 *   <li>{@link SpmApi#addModelListener(ModelLifecycleListener)} — learn when a model is installed for a
 *       player, so per-model assets can be prepared once.</li>
 *   <li>{@link SpmApi#registerExtension(SpmExtension)} — declare the extension itself so
 *       {@code /spm api} can list it for support purposes.</li>
 * </ul>
 *
 * <h2>Registration timing</h2>
 * <p>Register from your mod's client initialisation, before the first world is joined. Late registrations
 * are accepted (the registries are copy-on-write) but a first-person arm provider registered after SPM has
 * already rendered a frame only takes effect on the next frame.</p>
 *
 * <h2>Failure isolation</h2>
 * <p>Every call into an extension is wrapped: an exception is logged once per extension and that extension
 * is disabled for the rest of the session instead of breaking the render loop.</p>
 */
public final class SpmApi {

    /** Version of this API surface. Bumped whenever a breaking change is made. */
    public static final int API_VERSION = 1;

    private SpmApi() {
    }

    /** The API version this SPM build implements; compare against {@link #API_VERSION} of the version you compiled against. */
    public static int apiVersion() {
        return SpmApiRegistry.apiVersion();
    }

    /** Human-readable SPM version, e.g. {@code 2.4.2}. */
    public static String modVersion() {
        return SpmApiRegistry.modVersion();
    }

    /** True when this SPM build can serve {@code requiredApiVersion}. */
    public static boolean isCompatible(int requiredApiVersion) {
        return requiredApiVersion <= apiVersion();
    }

    /** Declares an extension so it shows up in {@code /spm api} and in support logs. */
    public static void registerExtension(SpmExtension extension) {
        SpmApiRegistry.registerExtension(extension);
    }

    /**
     * Registers a first-person arm provider.
     *
     * <p>Providers are polled in registration order. The first one whose {@link FirstPersonArmProvider#claimsArm}
     * returns {@code true} takes the arm: SPM stops submitting its own first-person hand and leaves the
     * vanilla arm render (which the claiming mod then animates) alone.</p>
     *
     * <p>Providers that only want to add motion on top of SPM's arm return {@code false} from
     * {@code claimsArm} and write into {@link FirstPersonArmPose} from {@code applyPose}.</p>
     */
    public static void registerArmProvider(FirstPersonArmProvider provider) {
        SpmApiRegistry.registerArmProvider(provider);
    }

    /**
     * Publishes a numeric Molang variable to model packs under {@code ext.<owner>.<name>}.
     *
     * @param qualifiedName {@code "<owner>.<name>"}, e.g. {@code "punchy.swing_progress"}
     * @param sampler       evaluated every animation step; must be side-effect free and cheap
     */
    public static void registerMolangVariable(String qualifiedName, java.util.function.DoubleSupplier sampler) {
        SpmApiRegistry.registerMolangVariable(qualifiedName, sampler);
    }

    /**
     * Publishes a Molang function to model packs: {@code ext.<owner>.<name>(x)}.
     *
     * @param qualifiedName {@code "<owner>.<name>"}
     */
    public static void registerMolangFunction(String qualifiedName, java.util.function.DoubleUnaryOperator function) {
        SpmApiRegistry.registerMolangFunction(qualifiedName, function);
    }

    /** Adds a listener for model install/removal on players. */
    public static void addModelListener(ModelLifecycleListener listener) {
        SpmApiRegistry.addModelListener(listener);
    }

    /** Short human-readable description of everything registered; used by {@code /spm api}. */
    public static java.util.List<String> describe() {
        return SpmApiRegistry.describe();
    }
}
