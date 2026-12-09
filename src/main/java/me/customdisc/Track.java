package me.customdisc;

import java.nio.file.Path;

/** A resolved, downloaded track. */
public record Track(String id, String url, String title, String uploader, long duration, Path file) {}
