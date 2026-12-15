package com.micaftic.morpher.util;

import com.mojang.brigadier.StringReader;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import net.minecraft.commands.ParseContext;
import net.minecraft.commands.arguments.ParticleArgument;
import net.minecraft.core.HolderGetter;
import net.minecraft.core.particles.ParticleOptions;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.world.flag.FeatureFlagSet;
import net.minecraft.world.level.Level;

import java.util.Optional;

/** Parse particle command syntax against the client's actual current registry lookup. */
public final class ParticleOptionsParser {
    private ParticleOptionsParser() { }

    public static ParticleOptions parse(Level level, String value) throws CommandSyntaxException {
        final var lookups = level.registryAccess();
        ParseContext context = new ParseContext.Simple(net.minecraft.server.permissions.PermissionSet.NO_PERMISSIONS, lookups, level.enabledFeatures(), net.minecraft.commands.arguments.ValidationWrapper.Provider.IMMEDIATE);
        return ParticleArgument.INSTANCE.parse(new StringReader(value), context);
    }
}