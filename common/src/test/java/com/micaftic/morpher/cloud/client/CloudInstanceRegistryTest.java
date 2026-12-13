package com.micaftic.morpher.cloud.client;

import com.micaftic.morpher.cloud.CloudInstanceConfig;
import org.junit.jupiter.api.Test;

import java.net.URI;
import java.nio.file.Files;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class CloudInstanceRegistryTest {
    @Test
    void missingRegistrySeedsOfficialCloud() throws Exception {
        var registry = new CloudInstanceRegistry(Files.createTempDirectory("spm-cloud-registry").resolve("instances.json"));

        registry.load();

        var official = registry.selected().orElseThrow();
        assertEquals("official", official.instanceId());
        assertEquals("Official Cloud", official.name());
        assertEquals("https://api.micaftic.top", official.instance().origin().toString());
        assertTrue(CloudInstanceRegistry.isBuiltinOfficial(official));
        assertFalse(CloudInstanceRegistry.isBuiltinOfficial(new CloudInstanceRegistry.CloudInstanceProfile(
                CloudInstanceConfig.v1("official", URI.create("https://cloud.example.org")), "Official Cloud")));
    }

    @Test
    void migratesRetiredOfficialDomainsWhateverTheirInstanceId() throws Exception {
        var file = Files.createTempDirectory("spm-cloud-domain-migration").resolve("instances.json");
        Files.writeString(file, """
                {"version":1,"selected_instance_id":"official","instances":[
                  {"instance_id":"official","origin":"https://micaftic.top","name":"Saved account"},
                  {"instance_id":"community","origin":"https://micafic.xyz","name":"Old official domain"},
                  {"instance_id":"workers","origin":"https://spm-cloud-official.robinson171.workers.dev","name":"Retired edge"}]}
                """);
        var registry = new CloudInstanceRegistry(file);
        registry.load();
        assertEquals("https://api.micaftic.top", registry.selected().orElseThrow().instance().origin().toString());
        assertEquals("Saved account", registry.selected().orElseThrow().name());
        // A retired origin is repaired even when the row was stored under another
        // instance id: micafic.xyz was the official domain before the move, so a
        // row pointing at it is the same instance, not a player's own server.
        assertTrue(registry.profiles().stream()
                .allMatch(profile -> "https://api.micaftic.top".equals(profile.instance().origin().toString())));
        assertEquals(1, registry.profiles().size());
        var restored = new CloudInstanceRegistry(file);
        restored.load();
        assertEquals(registry.selected(), restored.selected());
        registry.addOrReplace(new CloudInstanceRegistry.CloudInstanceProfile(
                CloudInstanceConfig.v1("official", URI.create("https://custom.example.org")), "Custom official"));
        registry.save();
        restored.load();
        assertEquals("https://custom.example.org", restored.selected().orElseThrow().instance().origin().toString());
    }

    @Test
    void leavesALiveLegacyApexAloneForPlayerAddedInstances() throws Exception {
        var file = Files.createTempDirectory("spm-cloud-apex").resolve("instances.json");
        Files.writeString(file, """
                {"version":2,"selected_instance_id":"mine","instances":[
                  {"instance_id":"mine","origin":"https://micaftic.top","name":"My deployment"}]}
                """);
        var registry = new CloudInstanceRegistry(file);
        registry.load();
        // micaftic.top still answers, so a non-official row pointing at it is
        // left untouched — only the built-in official entry gets canonicalised.
        assertEquals("https://micaftic.top", registry.selected().orElseThrow().instance().origin().toString());
    }

    @Test
    void recognisesRetiredHostsInEveryShapeAPlayerCanStoreThem() throws Exception {
        var file = Files.createTempDirectory("spm-cloud-host-shapes").resolve("instances.json");
        // Two letters apart from each other, and each can be typed by hand, pasted
        // from an old announcement, or normalised differently by the URI parser.
        Files.writeString(file, """
                {"version":2,"selected_instance_id":"short","instances":[
                  {"instance_id":"short","origin":"https://micaftic.xyz","name":"Old announcement"},
                  {"instance_id":"pasted","origin":"https://Micafic.xyz:443","name":"Pasted"},
                  {"instance_id":"dotted","origin":"https://micafic.xyz.","name":"Trailing dot"},
                  {"instance_id":"mine","origin":"https://custom.example.org","name":"Not ours"}]}
                """);
        var registry = new CloudInstanceRegistry(file);
        registry.load();
        // Every retired shape collapses onto the built-in official entry, so the
        // registry converges on two rows: the canonical one and the player's own.
        assertEquals(2, registry.profiles().size());
        assertEquals("https://api.micaftic.top",
                registry.find("official").orElseThrow().instance().origin().toString());
        // A host we never shipped stays exactly where the player put it.
        assertEquals("https://custom.example.org",
                registry.find("mine").orElseThrow().instance().origin().toString());
    }

    @Test
    void rewritesAnAlreadyMigratedRegistryOncePerVersion() throws Exception {
        var file = Files.createTempDirectory("spm-cloud-version").resolve("instances.json");
        var registry = new CloudInstanceRegistry(file);
        registry.addOrReplace(new CloudInstanceRegistry.CloudInstanceProfile(
                CloudInstanceConfig.v1("community", URI.create("https://micafic.xyz")), "Stale"));
        registry.save();
        var restored = new CloudInstanceRegistry(file);
        restored.load();
        // The retired row is folded into the built-in official entry, so the
        // registry converges on exactly one instance instead of keeping a dead
        // address alive under the id the player happened to use.
        assertEquals(1, restored.profiles().size());
        assertEquals("https://api.micaftic.top",
                restored.selected().orElseThrow().instance().origin().toString());
        assertTrue(Files.readString(file).contains("\"version\":2"));
        // A second load is a no-op: the version field records the migration.
        var reloaded = new CloudInstanceRegistry(file);
        reloaded.load();
        assertEquals(restored.selected(), reloaded.selected());
    }

    @Test
    void persistsOnlyInstanceMetadataAndSelection() throws Exception {
        var directory = Files.createTempDirectory("spm-cloud-registry");
        var file = directory.resolve("instances.json");
        var registry = new CloudInstanceRegistry(file);
        registry.addOrReplace(new CloudInstanceRegistry.CloudInstanceProfile(
                CloudInstanceConfig.v1("official", URI.create("https://cloud.example.org")), "Official Cloud"));
        registry.save();

        String json = Files.readString(file);
        assertFalse(json.contains("access_token"));
        assertFalse(json.contains("refresh_token"));

        var restored = new CloudInstanceRegistry(file);
        restored.load();
        assertEquals("official", restored.selected().orElseThrow().instanceId());
        assertEquals("Official Cloud", restored.selected().orElseThrow().name());
    }

    @Test
    void replacingAndRemovingKeepsSelectionConsistent() throws Exception {
        var registry = new CloudInstanceRegistry(Files.createTempDirectory("spm-cloud-registry").resolve("instances.json"));
        registry.addOrReplace(new CloudInstanceRegistry.CloudInstanceProfile(
                CloudInstanceConfig.v1("one", URI.create("https://one.example.org")), "One"));
        registry.addOrReplace(new CloudInstanceRegistry.CloudInstanceProfile(
                CloudInstanceConfig.v1("two", URI.create("https://two.example.org")), "Two"));
        registry.select("two");
        assertTrue(registry.remove("two"));
        assertEquals("one", registry.selected().orElseThrow().instanceId());
    }
}
