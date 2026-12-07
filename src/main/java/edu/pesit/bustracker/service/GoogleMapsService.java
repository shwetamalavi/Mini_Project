package edu.pesit.bustracker.service;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.json.JsonParser;
import org.springframework.boot.json.JsonParserFactory;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

@Service
public class GoogleMapsService {

    private final RoutingService routingService;
    private final ReverseGeocodingService reverseGeocodingService;
    private final JsonParser jsonParser = JsonParserFactory.getJsonParser();
    private final HttpClient httpClient = HttpClient.newBuilder()
            .connectTimeout(Duration.ofMillis(4000))
            .build();

    @Value("${app.google.maps.api-key:}")
    private String apiKey;

    public GoogleMapsService(RoutingService routingService, ReverseGeocodingService reverseGeocodingService) {
        this.routingService = routingService;
        this.reverseGeocodingService = reverseGeocodingService;
    }

    public boolean isGoogleApiConfigured() {
        return apiKey != null && !apiKey.trim().isEmpty();
    }

    public String getApiKey() {
        return apiKey != null ? apiKey.trim() : "";
    }

    /**
     * Calculates a dynamic road route from origin (e.g. actual live bus GPS) to any arbitrary destination
     * using Google Routes API v2 when configured, or live OSRM road routing otherwise.
     */
    @SuppressWarnings("unchecked")
    public RoutingService.RoadPathResult computeDynamicRoute(double originLat, double originLon, double destLat, double destLon) {
        if (isGoogleApiConfigured()) {
            try {
                String body = String.format(Locale.US, """
                    {
                      "origin": { "location": { "latLng": { "latitude": %.7f, "longitude": %.7f } } },
                      "destination": { "location": { "latLng": { "latitude": %.7f, "longitude": %.7f } } },
                      "travelMode": "DRIVE",
                      "routingPreference": "TRAFFIC_AWARE",
                      "polylineQuality": "OVERVIEW"
                    }
                    """, originLat, originLon, destLat, destLon);

                HttpRequest req = HttpRequest.newBuilder()
                        .uri(URI.create("https://routes.googleapis.com/directions/v2:computeRoutes"))
                        .timeout(Duration.ofMillis(5000))
                        .header("Content-Type", "application/json")
                        .header("X-Goog-Api-Key", getApiKey())
                        .header("X-Goog-FieldMask", "routes.distanceMeters,routes.duration,routes.polyline.encodedPolyline")
                        .POST(HttpRequest.BodyPublishers.ofString(body))
                        .build();

                HttpResponse<String> resp = httpClient.send(req, HttpResponse.BodyHandlers.ofString());
                if (resp.statusCode() == 200 && resp.body() != null) {
                    Map<String, Object> parsed = jsonParser.parseMap(resp.body());
                    if (parsed.get("routes") instanceof List<?> routes && !routes.isEmpty() && routes.get(0) instanceof Map<?, ?> r0) {
                        double meters = r0.get("distanceMeters") instanceof Number n ? n.doubleValue() : 0.0;
                        String durStr = r0.get("duration") != null ? r0.get("duration").toString() : "0s";
                        double seconds = parseDurationSeconds(durStr);

                        String encoded = null;
                        if (r0.get("polyline") instanceof Map<?, ?> polyMap && polyMap.get("encodedPolyline") != null) {
                            encoded = polyMap.get("encodedPolyline").toString();
                        }
                        List<double[]> coords = encoded != null ? decodePolyline(encoded) : List.of();
                        if (coords.size() >= 2 && meters > 0) {
                            double distKm = round2(meters / 1000.0);
                            double durMin = Math.max(1.0, round1(seconds / 60.0));
                            return new RoutingService.RoadPathResult(
                                    true, coords, routingService.serializeLatLonGeometry(coords),
                                    distKm, durMin, distKm, durMin, "google_routes_api"
                            );
                        }
                    }
                }
            } catch (Exception e) {
                System.err.println("[GoogleRoutesService notice]: " + e.getMessage());
            }
        }

        // Fallback to live OpenStreetMap OSRM driving route (never static or fake coordinates)
        List<double[]> waypoints = List.of(new double[]{originLat, originLon}, new double[]{destLat, destLon});
        return routingService.fetchRoadRouteGeometry(waypoints);
    }

    /**
     * Searches any destination with Google Places API (New) when configured, or live Nominatim/Photon places search.
     */
    @SuppressWarnings("unchecked")
    public List<Map<String, Object>> autocompletePlaces(String query) {
        if (query == null || query.trim().length() < 2) {
            return List.of();
        }
        String trimmed = query.trim();

        if (isGoogleApiConfigured()) {
            try {
                String safeInput = trimmed.replace("\\", "\\\\").replace("\"", "\\\"");
                String payload = """
                    {
                      "input": "%s",
                      "includedRegionCodes": ["in"],
                      "locationBias": {
                        "circle": {
                          "center": { "latitude": 13.9299, "longitude": 75.5681 },
                          "radius": 50000.0
                        }
                      }
                    }
                    """.formatted(safeInput);

                HttpRequest req = HttpRequest.newBuilder()
                        .uri(URI.create("https://places.googleapis.com/v1/places:autocomplete"))
                        .timeout(Duration.ofMillis(4500))
                        .header("Content-Type", "application/json")
                        .header("X-Goog-Api-Key", getApiKey())
                        .header("X-Goog-FieldMask", "suggestions.placePrediction.placeId,suggestions.placePrediction.text.text,suggestions.placePrediction.structuredFormat")
                        .POST(HttpRequest.BodyPublishers.ofString(payload))
                        .build();

                HttpResponse<String> resp = httpClient.send(req, HttpResponse.BodyHandlers.ofString());
                if (resp.statusCode() == 200 && resp.body() != null) {
                    Map<String, Object> parsed = jsonParser.parseMap(resp.body());
                    if (parsed.get("suggestions") instanceof List<?> sugs) {
                        List<Map<String, Object>> out = new ArrayList<>();
                        for (Object sObj : sugs) {
                            if (!(sObj instanceof Map<?, ?> sMap)) continue;
                            if (!(sMap.get("placePrediction") instanceof Map<?, ?> pred)) continue;
                            String placeId = pred.get("placeId") != null ? pred.get("placeId").toString() : null;
                            String fullText = null;
                            if (pred.get("text") instanceof Map<?, ?> tMap && tMap.get("text") != null) {
                                fullText = tMap.get("text").toString();
                            }
                            String mainText = fullText;
                            String secText = "";
                            if (pred.get("structuredFormat") instanceof Map<?, ?> sf) {
                                if (sf.get("mainText") instanceof Map<?, ?> mMap && mMap.get("text") != null) {
                                    mainText = mMap.get("text").toString();
                                }
                                if (sf.get("secondaryText") instanceof Map<?, ?> secMap && secMap.get("text") != null) {
                                    secText = secMap.get("text").toString();
                                }
                            }
                            if (placeId == null || mainText == null) continue;
                            Map<String, Object> entry = new LinkedHashMap<>();
                            entry.put("place_id", placeId);
                            entry.put("name", mainText);
                            entry.put("subtitle", !secText.isBlank() ? secText : fullText);
                            entry.put("description", fullText != null ? fullText : mainText);
                            entry.put("source", "google_places");
                            out.add(entry);
                        }
                        if (!out.isEmpty()) {
                            return out;
                        }
                    }
                }
            } catch (Exception e) {
                System.err.println("[GooglePlacesAutocomplete notice]: " + e.getMessage());
            }
        }

        // OpenStreetMap live geocoder search fallback (Nominatim + Photon)
        List<Map<String, Object>> osmPlaces = reverseGeocodingService.searchPlaces(trimmed);
        List<Map<String, Object>> mapped = new ArrayList<>();
        for (Map<String, Object> p : osmPlaces) {
            Map<String, Object> entry = new LinkedHashMap<>();
            String name = p.get("stop_name") != null ? p.get("stop_name").toString() : trimmed;
            String sub = p.get("subtitle") != null ? p.get("subtitle").toString() : "Karnataka, India";
            entry.put("place_id", "osm:" + p.get("latitude") + "," + p.get("longitude"));
            entry.put("name", name);
            entry.put("subtitle", sub);
            entry.put("description", name + " — " + sub);
            entry.put("latitude", p.get("latitude"));
            entry.put("longitude", p.get("longitude"));
            entry.put("source", p.get("source") != null ? p.get("source") : "nominatim");
            mapped.add(entry);
        }
        return mapped;
    }

    /**
     * Resolves a Google place_id (or osm:lat,lon) to exact coordinates.
     */
    @SuppressWarnings("unchecked")
    public Map<String, Object> getPlaceCoordinates(String placeId) {
        if (placeId == null || placeId.isBlank()) return null;
        if (placeId.startsWith("osm:")) {
            String[] parts = placeId.substring(4).split(",");
            if (parts.length == 2) {
                return Map.of(
                        "latitude", Double.parseDouble(parts[0].trim()),
                        "longitude", Double.parseDouble(parts[1].trim()),
                        "source", "osm"
                );
            }
        }
        if (!isGoogleApiConfigured()) return null;
        try {
            String encodedId = URLEncoder.encode(placeId, StandardCharsets.UTF_8);
            HttpRequest req = HttpRequest.newBuilder()
                    .uri(URI.create("https://places.googleapis.com/v1/places/" + encodedId))
                    .timeout(Duration.ofMillis(4000))
                    .header("X-Goog-Api-Key", getApiKey())
                    .header("X-Goog-FieldMask", "id,displayName,formattedAddress,location")
                    .GET()
                    .build();
            HttpResponse<String> resp = httpClient.send(req, HttpResponse.BodyHandlers.ofString());
            if (resp.statusCode() == 200 && resp.body() != null) {
                Map<String, Object> parsed = jsonParser.parseMap(resp.body());
                if (parsed.get("location") instanceof Map<?, ?> locMap) {
                    Object latObj = locMap.get("latitude");
                    Object lonObj = locMap.get("longitude");
                    if (latObj instanceof Number latN && lonObj instanceof Number lonN) {
                        String name = null;
                        if (parsed.get("displayName") instanceof Map<?, ?> dn && dn.get("text") != null) {
                            name = dn.get("text").toString();
                        }
                        Map<String, Object> out = new LinkedHashMap<>();
                        out.put("place_id", placeId);
                        out.put("name", name != null ? name : parsed.get("formattedAddress"));
                        out.put("formatted_address", parsed.get("formattedAddress"));
                        out.put("latitude", latN.doubleValue());
                        out.put("longitude", lonN.doubleValue());
                        out.put("source", "google_places");
                        return out;
                    }
                }
            }
        } catch (Exception e) {
            System.err.println("[GooglePlaceDetails notice]: " + e.getMessage());
        }
        return null;
    }

    private double parseDurationSeconds(String durStr) {
        if (durStr == null) return 0.0;
        String clean = durStr.trim().replace("s", "");
        try {
            return Double.parseDouble(clean);
        } catch (Exception e) {
            return 0.0;
        }
    }

    /**
     * Decodes a Google Encoded Polyline string into [lat, lon] coordinate pairs.
     */
    public List<double[]> decodePolyline(String encoded) {
        List<double[]> poly = new ArrayList<>();
        if (encoded == null || encoded.isEmpty()) return poly;
        int index = 0, len = encoded.length();
        int lat = 0, lng = 0;

        while (index < len) {
            int b, shift = 0, result = 0;
            do {
                b = encoded.charAt(index++) - 63;
                result |= (b & 0x1f) << shift;
                shift += 5;
            } while (b >= 0x20 && index < len);
            int dlat = ((result & 1) != 0 ? ~(result >> 1) : (result >> 1));
            lat += dlat;

            shift = 0;
            result = 0;
            while (index < len) {
                b = encoded.charAt(index++) - 63;
                result |= (b & 0x1f) << shift;
                shift += 5;
                if (b < 0x20) break;
            }
            int dlng = ((result & 1) != 0 ? ~(result >> 1) : (result >> 1));
            lng += dlng;

            poly.add(new double[]{lat / 1E5, lng / 1E5});
        }
        return poly;
    }

    private double round1(double v) {
        return BigDecimal.valueOf(v).setScale(1, RoundingMode.HALF_UP).doubleValue();
    }

    private double round2(double v) {
        return BigDecimal.valueOf(v).setScale(2, RoundingMode.HALF_UP).doubleValue();
    }
}
