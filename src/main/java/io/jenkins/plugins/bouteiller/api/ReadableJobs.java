package io.jenkins.plugins.bouteiller.api;

import hudson.model.Job;
import jenkins.model.Jenkins;
import org.springframework.security.access.AccessDeniedException;

/** Looks up the jobs of the API as the current user sees them. */
final class ReadableJobs {
    private ReadableJobs() {
    }

    /**
     * The job of this full name when the current user can read it, else {@code null}. Jenkins returns {@code null}
     * without Item/Discover, but throws with Item/Discover and without Item/Read: both mean the job does not exist for
     * this user, and one such job must not fail a whole list.
     */
    static Job<?, ?> find(String fullName) {
        try {
            return Jenkins.get().getItemByFullName(fullName, Job.class);
        } catch (AccessDeniedException e) {
            return null;
        }
    }
}
