package com.citeolivia.library;

import java.time.Instant;

/** A member of a project as shown to other members (display name only, no e-mail address). */
public record ProjectMember(Long userId, String displayName, ProjectRole role, Instant joinedAt, boolean me) {}
