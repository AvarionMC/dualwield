package org.avarion.dualwield.manager;

import org.bukkit.plugin.java.JavaPlugin;

public final class VersionManager {
    private final String version;

    public VersionManager(JavaPlugin plugin) {
        String[] craftBukkitPackage = plugin.getServer().getClass().getPackage().getName().split("\\.");

        if (craftBukkitPackage.length > 3) {
            this.version = craftBukkitPackage[3];
        } else {
            // Paper 1.20.5+ and Spigot 26.1+ have no revision in the package name.
            this.version = isPaper() ? "Paper" : "";
        }
    }

    private static boolean isPaper() {
        try {
            Class.forName("io.papermc.paper.configuration.Configuration");
            return true;
        } catch (ClassNotFoundException ignored) {
            return false;
        }
    }

    /**
     * The CraftBukkit revision, like "v1_20_R3", or "Paper" on a Paper server without one.
     */
    public String getVersion() {
        return version;
    }

    @SuppressWarnings("BooleanMethodIsAlwaysInverted")
    public boolean is_v1_9() {
        return version.matches("(?i)v1_9_R1|v1_9_R2");
    }

    @SuppressWarnings("BooleanMethodIsAlwaysInverted")
    public boolean is_v1_10() {
        return version.matches("(?i)v1_10_R1");
    }

    @SuppressWarnings("BooleanMethodIsAlwaysInverted")
    public boolean is_v1_11() {
        return version.matches("(?i)v1_11_R1");
    }
}
