package com.citeolivia.user;

import org.springframework.boot.test.context.TestComponent;

/** Test access to the package-private trial reminder job. */
@TestComponent
public class TrialRemindersAccess {

    private final TrialReminders reminders;

    TrialRemindersAccess(TrialReminders reminders) {
        this.reminders = reminders;
    }

    public void runNow() {
        reminders.run();
    }
}
