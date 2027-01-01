package com.digiyac.core.geo.dto;

public record ReverseGeocodeResponse(
        String name,
        String subtitle,
        double lat,
        double lng,
        String city,
        String region,
        String provider
) {
}
