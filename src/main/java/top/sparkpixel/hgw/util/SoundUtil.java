package top.sparkpixel.hgw.util;

import top.sparkpixel.hgw.HappyGhastWar;
import org.bukkit.Location;
import org.bukkit.NamespacedKey;
import org.bukkit.Registry;
import org.bukkit.Sound;
import org.bukkit.World;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.entity.Player;

import java.util.Locale;

/**
 * Configurable sound effects: all game sound effects are played through this class; the sounds themselves are configured in config.yml under
 * {@code sounds.<key>}, and unconfigured keys use the in-code default (fallback).
 * <p>
 * Config value format (comma-separated):
 * <pre>
 * sounds:
 *   game-start: 'entity.player.levelup'            # namespaced key (recommended)
 *   countdown: 'UI_BUTTON_CLICK'                   # legacy enum constant names also work
 *   airdrop-land: 'block.anvil.land,0.6,1.4'       # optional volume,pitch
 * </pre>
 */
public final class SoundUtil {

    /** Parse result: sound + volume + pitch */
    private record Play(Sound sound, float volume, float pitch) {
    }

    private SoundUtil() {
    }

    /** Resolves a sound config (falls back to the default sound and default volume/pitch if unconfigured or parsing fails) */
    private static Play resolve(String key, Sound fallback, float volume, float pitch) {
        FileConfiguration config = HappyGhastWar.config;
        if (config != null) {
            String raw = config.getString("sounds." + key);
            if (raw != null && !raw.isBlank()) {
                String[] parts = raw.split(",");
                Sound sound = parse(parts[0].trim(), fallback);
                float vol = parts.length > 1 ? parseFloat(parts[1], volume) : volume;
                float pit = parts.length > 2 ? parseFloat(parts[2], pitch) : pitch;
                return new Play(sound, vol, pit);
            }
        }
        return new Play(fallback, volume, pitch);
    }

    /** Gets only the sound (for places with custom playback) */
    public static Sound get(String key, Sound fallback) {
        return resolve(key, fallback, 1.0f, 1.0f).sound();
    }

    /** Plays a sound for a player (at their location) */
    public static void play(Player player, String key, Sound fallback, float volume, float pitch) {
        Play play = resolve(key, fallback, volume, pitch);
        player.playSound(player.getLocation(), play.sound(), play.volume(), play.pitch());
    }

    /** Plays a sound at a location in the given world (audible to all nearby players) */
    public static void playAt(World world, Location location, String key, Sound fallback, float volume, float pitch) {
        Play play = resolve(key, fallback, volume, pitch);
        world.playSound(location, play.sound(), play.volume(), play.pitch());
    }

    /** Sound name -> Sound: look up by namespaced key first, then match by legacy enum constant name, falling back to the default on failure */
    private static Sound parse(String name, Sound fallback) {
        if (name.isEmpty()) {
            return fallback;
        }
        try {
            Sound byKey = Registry.SOUNDS.get(NamespacedKey.minecraft(name.toLowerCase(Locale.ROOT)));
            if (byKey != null) {
                return byKey;
            }
        } catch (IllegalArgumentException ignored) {
            // Invalid key characters; fall through to enum name matching
        }
        // Compatible with legacy enum constant names (e.g. ENTITY_PLAYER_LEVELUP): lowercase registry keys with '.'/'_' stripped for comparison
        String normalized = name.toLowerCase(Locale.ROOT).replace(".", "").replace("_", "");
        for (Sound sound : Registry.SOUNDS) {
            NamespacedKey nk = Registry.SOUNDS.getKey(sound);
            if (nk == null) {
                continue;
            }
            String key = nk.getKey().replace(".", "").replace("_", "");
            if (key.equals(normalized)) {
                return sound;
            }
        }
        return fallback;
    }

    private static float parseFloat(String raw, float fallback) {
        try {
            return Float.parseFloat(raw.trim());
        } catch (NumberFormatException e) {
            return fallback;
        }
    }
}
