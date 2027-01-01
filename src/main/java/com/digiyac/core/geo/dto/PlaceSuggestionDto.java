package com.digiyac.core.geo.dto;

public record PlaceSuggestionDto(
        String id,
        String name,
        String subtitle,
        Double lat,
        Double lng,
        String city,
        String region,
        String provider,
        boolean needsDetails,
        String category,
        String digitalAddress
) {
    public PlaceSuggestionDto(
            String id,
            String name,
            String subtitle,
            double lat,
            double lng,
            String city,
            String region,
            String provider
    ) {
        this(id, name, subtitle, lat, lng, city, region, provider, false, null, null);
    }
}
