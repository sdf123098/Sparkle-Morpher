package com.micaftic.morpher.cloud.client;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.micaftic.morpher.cloud.CloudInstanceConfig;

import java.io.IOException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/**
 * Cross-platform registry for trusted Cloud instance origins.
 *
 * <p>Only non-secret instance metadata is persisted. Access/refresh tokens
 * belong to {@link CloudSession} and are intentionally absent from this
 * format.</p>
 */
public final class CloudInstanceRegistry {
    private static final org.slf4j.Logger LOGGER =
            org.slf4j.LoggerFactory.getLogger("SparkleMorpher/Cloud");
    /** Registry format version; bumped so an already-loaded file is rewritten once. */
    private static final int REGISTRY_VERSION = 2;
    private static final CloudInstanceProfile BUILTIN_OFFICIAL = new CloudInstanceProfile(
            CloudInstanceConfig.v1("official", URI.create("https://api.micaftic.top")),
            "Official Cloud");
    /** Apex that still answers; only the built-in official entry is rewritten onto the canonical API host. */
    private static final CloudInstanceConfig PREVIOUS_OFFICIAL = CloudInstanceConfig.v1("official",
            URI.create("https://micaftic.top"));
    /**
     * Hosts that used to be this instance and cannot serve a client any more.
     *
     * <p>{@code micafic.xyz} was the official domain before the move to
     * api.micaftic.top; DNS still answers there but the edge never delivers a
     * response, so every request ends as a client-side timeout.
     * {@code micaftic.xyz} is the domain before that one and no longer resolves
     * at all — two letters apart from its successor, so a player who copied it
     * from an old announcement, or read it wrong once, keeps a dead row forever.
     * The workers.dev address is a retired Cloudflare deployment. A registry
     * still carrying any of them can never sign in, so they are rewritten
     * whatever {@code instance_id} they were stored under.</p>
     *
     * <p>Matched by host, not by the whole URI: a trailing port, a trailing
     * root slash, an upper-case host or a trailing dot are all the same server
     * and must not escape the repair.</p>
     */
    private static final java.util.Set<String> RETIRED_HOSTS = java.util.Set.of(
            "micafic.xyz",
            "www.micafic.xyz",
            "micaftic.xyz",
            "www.micaftic.xyz",
            "spm-cloud-official.robinson171.workers.dev");

    private final Path file;
    private List<CloudInstanceProfile> profiles = List.of();
    private String selectedInstanceId;

    public CloudInstanceRegistry(Path file) {
        this.file = Objects.requireNonNull(file, "file").toAbsolutePath().normalize();
    }

    public synchronized void load() throws IOException {
        if (!Files.isRegularFile(file)) {
            profiles = List.of(BUILTIN_OFFICIAL);
            selectedInstanceId = BUILTIN_OFFICIAL.instanceId();
            return;
        }
        try {
            JsonObject root = JsonParser.parseString(Files.readString(file, StandardCharsets.UTF_8)).getAsJsonObject();
            List<CloudInstanceProfile> loaded = new ArrayList<>();
            boolean migrated = false;
            JsonElement entries = root.get("instances");
            if (entries != null && entries.isJsonArray()) {
                for (JsonElement entry : entries.getAsJsonArray()) {
                    CloudInstanceProfile profile = parseProfile(entry.getAsJsonObject());
                    CloudInstanceConfig canonical = canonicalize(profile.instance());
                    if (!canonical.equals(profile.instance())) {
                        profile = new CloudInstanceProfile(canonical, profile.name());
                        migrated = true;
                    }
                    loaded.add(profile);
                }
            }
            profiles = deduplicate(loaded);
            selectedInstanceId = nullableText(root, "selected_instance_id");
            if (selectedInstanceId != null && find(selectedInstanceId).isEmpty()) {
                // The selected row was itself a retired origin, so it collapsed into
                // the built-in official entry. Follow the repair instead of dropping
                // the selection, otherwise the client starts with no instance at all.
                selectedInstanceId = migrated && find(BUILTIN_OFFICIAL.instanceId()).isPresent()
                        ? BUILTIN_OFFICIAL.instanceId()
                        : null;
            }
            // A version bump rewrites the file even when no row needed repair, so the
            // registry records which migration it has already been through.
            if (migrated || rootVersion(root) != REGISTRY_VERSION) {
                try {
                    save();
                } catch (IOException | RuntimeException failure) {
                    // The repaired rows are already in memory. A disk that refuses this
                    // one rewrite (read-only install, file held by another process) must
                    // not cost the player the whole registry and the session with it.
                    LOGGER.warn("Cloud instance registry could not be rewritten after migration: {}", file, failure);
                }
            }
        } catch (RuntimeException failure) {
            throw new IOException("Malformed Cloud instance registry: " + file, failure);
        }
    }

    /**
     * Map a stored instance onto the origin this client must talk to.
     *
     * <p>Two different repairs live here. A retired origin is replaced whatever
     * its {@code instance_id} is, because it can no longer serve anyone. A live
     * legacy official origin (the apex) is only rewritten for the built-in
     * official entry: the same host may legitimately be a player's own
     * deployment, and that row must keep pointing at whatever the player chose.
     * </p>
     */
    private static CloudInstanceConfig canonicalize(CloudInstanceConfig instance) {
        if (isRetiredHost(instance.origin())) return BUILTIN_OFFICIAL.instance();
        if (PREVIOUS_OFFICIAL.equals(instance)) return BUILTIN_OFFICIAL.instance();
        return instance;
    }

    private static boolean isRetiredHost(URI origin) {
        String host = origin.getHost();
        if (host == null) return false;
        host = host.toLowerCase(java.util.Locale.ROOT);
        if (host.endsWith(".")) host = host.substring(0, host.length() - 1);
        return RETIRED_HOSTS.contains(host);
    }

    public synchronized void save() throws IOException {
        Path parent = file.getParent();
        if (parent != null) Files.createDirectories(parent);
        JsonObject root = new JsonObject();
        root.addProperty("version", REGISTRY_VERSION);
        if (selectedInstanceId == null) root.add("selected_instance_id", com.google.gson.JsonNull.INSTANCE);
        else root.addProperty("selected_instance_id", selectedInstanceId);
        JsonArray entries = new JsonArray();
        profiles.stream().sorted(Comparator.comparing(CloudInstanceProfile::instanceId)).forEach(profile -> entries.add(profileJson(profile)));
        root.add("instances", entries);
        Path temp = file.resolveSibling(file.getFileName() + ".tmp");
        Files.writeString(temp, root.toString(), StandardCharsets.UTF_8);
        try {
            Files.move(temp, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        } catch (AtomicMoveNotSupportedException ignored) {
            Files.move(temp, file, StandardCopyOption.REPLACE_EXISTING);
        } finally {
            Files.deleteIfExists(temp);
        }
    }

    public synchronized void addOrReplace(CloudInstanceProfile profile) {
        Objects.requireNonNull(profile, "profile");
        List<CloudInstanceProfile> next = new ArrayList<>(profiles);
        next.removeIf(existing -> existing.instanceId().equals(profile.instanceId()));
        next.add(profile);
        profiles = deduplicate(next);
        if (selectedInstanceId == null) selectedInstanceId = profile.instanceId();
    }

    public synchronized boolean remove(String instanceId) {
        boolean removed = profiles.stream().anyMatch(profile -> profile.instanceId().equals(instanceId));
        if (!removed) return false;
        profiles = profiles.stream().filter(profile -> !profile.instanceId().equals(instanceId)).toList();
        if (instanceId.equals(selectedInstanceId)) selectedInstanceId = profiles.isEmpty() ? null : profiles.getFirst().instanceId();
        return true;
    }

    public synchronized void select(String instanceId) {
        if (find(instanceId).isEmpty()) throw new IllegalArgumentException("Unknown Cloud instance: " + instanceId);
        selectedInstanceId = instanceId;
    }

    public synchronized List<CloudInstanceProfile> profiles() {
        return List.copyOf(profiles);
    }

    public synchronized Optional<CloudInstanceProfile> selected() {
        return selectedInstanceId == null ? Optional.empty() : find(selectedInstanceId);
    }

    public static boolean isBuiltinOfficial(CloudInstanceProfile profile) {
        return profile != null && BUILTIN_OFFICIAL.instance().equals(profile.instance());
    }

    public synchronized Optional<CloudInstanceProfile> find(String instanceId) {
        return profiles.stream().filter(profile -> profile.instanceId().equals(instanceId)).findFirst();
    }

    /**
     * Collapse rows that ended up with the same instance id.
     *
     * <p>Order matters: migration can turn a retired origin into the canonical
     * one, leaving two rows keyed {@code official}. The built-in entry must win,
     * otherwise a stale row written later in the file would undo the repair.</p>
     */
    private static List<CloudInstanceProfile> deduplicate(List<CloudInstanceProfile> entries) {
        java.util.LinkedHashMap<String, CloudInstanceProfile> unique = new java.util.LinkedHashMap<>();
        for (CloudInstanceProfile entry : entries) {
            CloudInstanceProfile existing = unique.get(entry.instanceId());
            if (existing == null) {
                unique.put(entry.instanceId(), entry);
            } else if (!isBuiltinOfficial(existing)) {
                // A repair that produced the canonical entry outranks the stale row
                // it replaced; two ordinary rows keep the later one, as before.
                unique.put(entry.instanceId(), entry);
            }
        }
        return List.copyOf(unique.values());
    }

    private static CloudInstanceProfile parseProfile(JsonObject object) {
        return new CloudInstanceProfile(
                CloudInstanceConfig.v1(required(object, "instance_id"), URI.create(required(object, "origin"))),
                required(object, "name"));
    }

    private static JsonObject profileJson(CloudInstanceProfile profile) {
        JsonObject object = new JsonObject();
        object.addProperty("instance_id", profile.instanceId());
        object.addProperty("origin", profile.instance().origin().toString());
        object.addProperty("name", profile.name());
        object.addProperty("protocol", profile.instance().protocolVersion());
        return object;
    }

    private static String required(JsonObject object, String name) {
        String value = nullableText(object, name);
        if (value == null) throw new IllegalArgumentException("Missing Cloud instance field: " + name);
        return value;
    }

    private static String nullableText(JsonObject object, String name) {
        return object.has(name) && !object.get(name).isJsonNull() && !object.get(name).getAsString().isBlank()
                ? object.get(name).getAsString()
                : null;
    }

    /** Absent or unparsable version means "written before migrations were versioned". */
    private static int rootVersion(JsonObject root) {
        try {
            return root.has("version") && !root.get("version").isJsonNull()
                    ? root.get("version").getAsInt()
                    : 0;
        } catch (RuntimeException ignored) {
            return 0;
        }
    }

    public record CloudInstanceProfile(CloudInstanceConfig instance, String name) {
        public CloudInstanceProfile {
            Objects.requireNonNull(instance, "instance");
            if (name == null || name.isBlank() || name.length() > 256 || name.indexOf('\r') >= 0 || name.indexOf('\n') >= 0) {
                throw new IllegalArgumentException("Cloud instance name must be a non-empty single-line value");
            }
        }

        public String instanceId() {
            return instance.instanceId();
        }
    }
}
