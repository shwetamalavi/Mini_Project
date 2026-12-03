package edu.pesit.bustracker.service;

import edu.pesit.bustracker.model.BusStop;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

@Service
public class RoutingService {

    private static final Pattern DIST_PATTERN = Pattern.compile("\"distance\"\\s*:\\s*([0-9]+(?:\\.[0-9]+)?)");
    private static final Pattern DUR_PATTERN = Pattern.compile("\"duration\"\\s*:\\s*([0-9]+(?:\\.[0-9]+)?)");

    private final HaversineService haversineService;
    private final HttpClient httpClient = HttpClient.newBuilder()
            .connectTimeout(Duration.ofMillis(3500))
            .build();

    private static final long CACHE_TTL_MS = 30_000L;
    private final Map<String, CachedRoute> routeCache = new ConcurrentHashMap<>();

    public RoutingService(HaversineService haversineService) {
        this.haversineService = haversineService;
    }

    public static class RoadEstimate {
        public final double distanceKm;
        public final double durationMinutes;
        public final String source;

        public RoadEstimate(double distanceKm, double durationMinutes, String source) {
            this.distanceKm = distanceKm;
            this.durationMinutes = durationMinutes;
            this.source = source;
        }
    }

    private static class CachedRoute {
        final RoadEstimate estimate;
        final long expiresAtMs;

        CachedRoute(RoadEstimate estimate, long expiresAtMs) {
            this.estimate = estimate;
            this.expiresAtMs = expiresAtMs;
        }
    }

    /**
     * Query OSRM public driving router for actual road distance & travel duration,
     * falling back cleanly to geometric distance if external routing is unreachable.
     */
    public RoadEstimate calculateRoadEstimate(double busLat, double busLon, double stopLat, double stopLon) {
        double straightKm = haversineService.calculateDistance(busLat, busLon, stopLat, stopLon);
        if (straightKm <= 0.15) {
            return new RoadEstimate(straightKm, 0.0, "direct_proximity");
        }

        String cacheKey = String.format(Locale.US, "%.3f,%.3f->%.4f,%.4f",
                Math.round(busLat * 1000.0) / 1000.0,
                Math.round(busLon * 1000.0) / 1000.0,
                stopLat, stopLon);

        CachedRoute cached = routeCache.get(cacheKey);
        long now = System.currentTimeMillis();
        if (cached != null && now < cached.expiresAtMs) {
            return cached.estimate;
        }

        try {
            String url = String.format(Locale.US,
                    "https://router.project-osrm.org/route/v1/driving/%.6f,%.6f;%.6f,%.6f?overview=false",
                    busLon, busLat, stopLon, stopLat);
            HttpRequest req = HttpRequest.newBuilder()
                    .uri(URI.create(url))
                    .timeout(Duration.ofMillis(4500))
                    .header("User-Agent", "TRANSITX-BusTracker/1.0")
                    .GET()
                    .build();

            HttpResponse<String> resp = httpClient.send(req, HttpResponse.BodyHandlers.ofString());
            if (resp.statusCode() == 200 && resp.body() != null && resp.body().contains("\"routes\"")) {
                String body = resp.body();
                int routesIdx = body.indexOf("\"routes\"");
                String slice = body.substring(routesIdx);
                Matcher dMatch = DIST_PATTERN.matcher(slice);
                Matcher tMatch = DUR_PATTERN.matcher(slice);
                if (dMatch.find() && tMatch.find()) {
                    double meters = Double.parseDouble(dMatch.group(1));
                    double seconds = Double.parseDouble(tMatch.group(1));
                    if (meters >= 0 && seconds >= 0) {
                        double km = BigDecimal.valueOf(meters / 1000.0)
                                .setScale(2, RoundingMode.HALF_UP).doubleValue();
                        double mins = Math.max(1.0, seconds / 60.0);
                        RoadEstimate est = new RoadEstimate(km, mins, "osrm_road");
                        routeCache.put(cacheKey, new CachedRoute(est, now + CACHE_TTL_MS));
                        return est;
                    }
                }
            }
        } catch (Exception ignored) {
            // Fall through cleanly to local distance estimation when OSRM is unavailable
        }

        double estRoadKm = BigDecimal.valueOf(straightKm * 1.18).setScale(2, RoundingMode.HALF_UP).doubleValue();
        RoadEstimate fallback = new RoadEstimate(estRoadKm, (estRoadKm / 30.0) * 60.0, "haversine_fallback");
        routeCache.put(cacheKey, new CachedRoute(fallback, now + 10_000L));
        return fallback;
    }

    /**
     * Calculate minimum distance (in km) from the bus's GPS location to any segment of the route stops.
     */
    public double calculateMinRouteDistanceKm(double busLat, double busLon, List<BusStop> stops) {
        if (stops == null || stops.isEmpty()) {
            return 0.0;
        }
        if (stops.size() == 1) {
            BusStop s = stops.get(0);
            if (s.getLatitude() == null || s.getLongitude() == null) return 0.0;
            return haversineService.calculateDistance(busLat, busLon,
                    s.getLatitude().doubleValue(), s.getLongitude().doubleValue());
        }

        double minDistKm = Double.MAX_VALUE;
        for (int i = 0; i < stops.size() - 1; i++) {
            BusStop s1 = stops.get(i);
            BusStop s2 = stops.get(i + 1);
            if (s1.getLatitude() == null || s1.getLongitude() == null
                    || s2.getLatitude() == null || s2.getLongitude() == null) {
                continue;
            }
            double lat1 = s1.getLatitude().doubleValue();
            double lon1 = s1.getLongitude().doubleValue();
            double lat2 = s2.getLatitude().doubleValue();
            double lon2 = s2.getLongitude().doubleValue();

            double dLat = lat2 - lat1;
            double dLon = lon2 - lon1;
            double lenSq = dLat * dLat + dLon * dLon;
            double t = lenSq > 0 ? ((busLat - lat1) * dLat + (busLon - lon1) * dLon) / lenSq : 0.0;
            double tClamped = Math.max(0.0, Math.min(1.0, t));
            double projLat = lat1 + tClamped * dLat;
            double projLon = lon1 + tClamped * dLon;
            double segDist = haversineService.calculateDistance(busLat, busLon, projLat, projLon);
            if (segDist < minDistKm) {
                minDistKm = segDist;
            }
        }
        return minDistKm == Double.MAX_VALUE ? 0.0 : BigDecimal.valueOf(minDistKm).setScale(2, RoundingMode.HALF_UP).doubleValue();
    }

    public static final double ON_ROUTE_CORRIDOR_KM = 1.0;

    public static class RouteAnalysis {
        public final boolean outsideRoute;
        public final double offRouteKm;
        public final int bestSegmentIdx;
        public final double segmentFraction;
        public final int nextStopIdx;
        public final BusStop nextStop;
        public final double nextStopDistanceKm;
        public final double progressPercent;
        public final double totalRouteKm;
        public final double remainingToEndKm;

        public RouteAnalysis(boolean outsideRoute, double offRouteKm, int bestSegmentIdx, double segmentFraction,
                int nextStopIdx, BusStop nextStop, double nextStopDistanceKm, double progressPercent,
                double totalRouteKm, double remainingToEndKm) {
            this.outsideRoute = outsideRoute;
            this.offRouteKm = offRouteKm;
            this.bestSegmentIdx = bestSegmentIdx;
            this.segmentFraction = segmentFraction;
            this.nextStopIdx = nextStopIdx;
            this.nextStop = nextStop;
            this.nextStopDistanceKm = nextStopDistanceKm;
            this.progressPercent = progressPercent;
            this.totalRouteKm = totalRouteKm;
            this.remainingToEndKm = remainingToEndKm;
        }
    }

    /**
     * Compare driver GPS against scheduled route stop coordinates in MySQL to verify whether
     * the bus is on or outside the scheduled route, and compute sequence progress when on-route.
     */
    public RouteAnalysis analyzeRouteProgress(double busLat, double busLon, Double accuracyMeters, List<BusStop> stops) {
        if (stops == null || stops.isEmpty() || !Double.isFinite(busLat) || !Double.isFinite(busLon)) {
            return new RouteAnalysis(true, 0.0, -1, 0.0, -1, null, 0.0, 0.0, 0.0, 0.0);
        }

        int n = stops.size();
        double[] segCumKm = new double[n];
        double totalKm = 0.0;
        for (int i = 1; i < n; i++) {
            BusStop prev = stops.get(i - 1);
            BusStop curr = stops.get(i);
            if (prev.getLatitude() != null && prev.getLongitude() != null
                    && curr.getLatitude() != null && curr.getLongitude() != null) {
                totalKm += haversineService.calculateDistance(
                        prev.getLatitude().doubleValue(), prev.getLongitude().doubleValue(),
                        curr.getLatitude().doubleValue(), curr.getLongitude().doubleValue());
            }
            segCumKm[i] = totalKm;
        }

        double[] stopDists = new double[n];
        for (int i = 0; i < n; i++) {
            BusStop s = stops.get(i);
            stopDists[i] = (s.getLatitude() != null && s.getLongitude() != null)
                    ? haversineService.calculateDistance(busLat, busLon,
                            s.getLatitude().doubleValue(), s.getLongitude().doubleValue())
                    : Double.MAX_VALUE;
        }

        if (n == 1) {
            double d0 = stopDists[0];
            boolean outside = d0 > ON_ROUTE_CORRIDOR_KM;
            return new RouteAnalysis(outside, round2(d0), 0, outside ? 0.0 : 1.0,
                    outside ? -1 : 0, outside ? null : stops.get(0), round2(d0),
                    outside ? 0.0 : (d0 <= 0.12 ? 100.0 : 0.0), 0.0, round2(d0));
        }

        int bestSegIdx = 0;
        double minPerpDistKm = Double.MAX_VALUE;
        double bestT = 0.0;

        for (int i = 0; i < n - 1; i++) {
            BusStop s1 = stops.get(i);
            BusStop s2 = stops.get(i + 1);
            if (s1.getLatitude() == null || s1.getLongitude() == null
                    || s2.getLatitude() == null || s2.getLongitude() == null) {
                continue;
            }
            double lat1 = s1.getLatitude().doubleValue();
            double lon1 = s1.getLongitude().doubleValue();
            double lat2 = s2.getLatitude().doubleValue();
            double lon2 = s2.getLongitude().doubleValue();

            double dLat = lat2 - lat1;
            double dLon = lon2 - lon1;
            double lenSq = dLat * dLat + dLon * dLon;
            double t = lenSq > 0 ? ((busLat - lat1) * dLat + (busLon - lon1) * dLon) / lenSq : 0.0;
            double tClamped = Math.max(0.0, Math.min(1.0, t));
            double projLat = lat1 + tClamped * dLat;
            double projLon = lon1 + tClamped * dLon;
            double segDist = haversineService.calculateDistance(busLat, busLon, projLat, projLon);
            if (segDist < minPerpDistKm) {
                minPerpDistKm = segDist;
                bestSegIdx = i;
                bestT = tClamped;
            }
        }

        double offRouteKm = minPerpDistKm == Double.MAX_VALUE ? 0.0 : round2(minPerpDistKm);
        if (offRouteKm > ON_ROUTE_CORRIDOR_KM) {
            return new RouteAnalysis(true, offRouteKm, -1, 0.0, -1, null, 0.0, 0.0, round2(totalKm), 0.0);
        }

        double accMeters = accuracyMeters != null ? accuracyMeters : 30.0;
        double arrivalRadiusKm = Math.max(0.05, Math.min(0.12, (accMeters * 1.2) / 1000.0));

        int nextStopIdx;
        if (bestSegIdx == 0 && bestT <= 0.02 && stopDists[0] > arrivalRadiusKm) {
            nextStopIdx = 0;
        } else if (stopDists[bestSegIdx] <= arrivalRadiusKm) {
            nextStopIdx = Math.min(n - 1, bestSegIdx);
        } else {
            nextStopIdx = Math.min(n - 1, bestSegIdx + 1);
        }

        double segLen = segCumKm[bestSegIdx + 1] - segCumKm[bestSegIdx];
        double travelledKm = segCumKm[bestSegIdx] + bestT * segLen;
        double remainingToEndKm = Math.max(0.0, totalKm - travelledKm);
        double progressPct = totalKm > 0 ? Math.max(0.0, Math.min(100.0, (travelledKm / totalKm) * 100.0)) : 0.0;

        BusStop nextStop = stops.get(nextStopIdx);
        double nextStopDist = round2(stopDists[nextStopIdx]);

        return new RouteAnalysis(false, offRouteKm, bestSegIdx, round2(bestT),
                nextStopIdx, nextStop, nextStopDist, round2(progressPct), round2(totalKm), round2(remainingToEndKm));
    }

    /**
     * Calculates scheduled route remaining distance (in km) from current bus GPS along
     * stops[nextStopIdx .. targetIdx] so curved routes are measured along the route sequence.
     */
    public double calculateScheduledRemainingDistanceKm(
            double busLat, double busLon, List<BusStop> stops, int nextStopIdx, int targetIdx) {
        if (stops == null || stops.isEmpty() || targetIdx < 0 || targetIdx >= stops.size()) {
            return 0.0;
        }
        int startIdx = Math.max(0, Math.min(nextStopIdx, targetIdx));
        BusStop firstTarget = stops.get(startIdx);
        double firstDistKm = calculateRoadEstimate(busLat, busLon,
                firstTarget.getLatitude().doubleValue(), firstTarget.getLongitude().doubleValue()).distanceKm;
        double total = firstDistKm;
        for (int i = startIdx + 1; i <= targetIdx; i++) {
            BusStop p = stops.get(i - 1);
            BusStop c = stops.get(i);
            if (p.getLatitude() != null && p.getLongitude() != null && c.getLatitude() != null && c.getLongitude() != null) {
                total += haversineService.calculateDistance(
                        p.getLatitude().doubleValue(), p.getLongitude().doubleValue(),
                        c.getLatitude().doubleValue(), c.getLongitude().doubleValue());
            }
        }
        return round2(total);
    }

    private static double round2(double v) {
        return BigDecimal.valueOf(v).setScale(2, RoundingMode.HALF_UP).doubleValue();
    }
}
