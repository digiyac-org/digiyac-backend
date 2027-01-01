package com.digiyac.core.geo.dto;

public record PlaceSuggestionDto(
        String id,
        String name,
        String subtitle,
        double lat,
        double lng,
        String city,
        String region,
        String provider
) {
}
