package com.lifescript.scheduler;

public enum EntryType {
    ROUTINE,
    EVENT,
    TASK,
    // The break after a task; its name is the task's.
    BREAK
}
