package dev.discovery.catalog;

import java.util.List;

public record Title(String id, String name, Integer releaseYear, String description, List<String> genres) {}
