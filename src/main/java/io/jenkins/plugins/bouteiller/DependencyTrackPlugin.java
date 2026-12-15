package io.jenkins.plugins.bouteiller;

import hudson.PluginWrapper;
import jenkins.model.Jenkins;

/**
 * Whether the optional Dependency-Track plugin is installed. Only this class may be used before checking: the class
 * of the {@code dependencytrack} package that reads the actions of that plugin fails to load without it.
 */
public final class DependencyTrackPlugin {
    private DependencyTrackPlugin() {}

    /** The {@code dependency-track} plugin, whose {@code dependencyTrackPublisher} step uploads BOMs. */
    public static boolean isInstalled() {
        PluginWrapper plugin = Jenkins.get().getPluginManager().getPlugin("dependency-track");
        return plugin != null && plugin.isActive();
    }
}
