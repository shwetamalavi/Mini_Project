package edu.pesit.bustracker.controller;

import edu.pesit.bustracker.dao.BusDao;
import edu.pesit.bustracker.dao.LocationDao;
import edu.pesit.bustracker.dao.RouteDao;
import edu.pesit.bustracker.dao.TripDao;
import edu.pesit.bustracker.model.*;
import edu.pesit.bustracker.service.AdminAuthService;
import edu.pesit.bustracker.service.DynamicRoutingService;
import edu.pesit.bustracker.service.GoogleMapsService;
import edu.pesit.bustracker.service.HaversineService;
import edu.pesit.bustracker.service.LiveLocationStreamService;
import edu.pesit.bustracker.service.ReverseGeocodingService;
import edu.pesit.bustracker.service.RoutingService;
import jakarta.servlet.http.HttpSession;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.math.BigDecimal;
import java.sql.Timestamp;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api")
public class ApiController {

    private final BusDao busDao;
    private final RouteDao routeDao;
    private final LocationDao locationDao;
    private final TripDao tripDao;
    private final HaversineService haversineService;
    private final LiveLocationStreamService liveLocationStreamService;
    private final RoutingService routingService;
    private final ReverseGeocodingService reverseGeocodingService;
    private final AdminAuthService adminAuthService;
    private final DynamicRoutingService dynamicRoutingService;
    private final GoogleMapsService googleMapsService;

    @Value("${app.firebase.api-key:}")
    private String firebaseApiKey;

    @Value("${app.firebase.auth-domain:}")
    private String firebaseAuthDomain;

    @Value("${app.firebase.database-url:}")
    private String firebaseDatabaseUrl;

    @Value("${app.firebase.project-id:}")
    private String firebaseProjectId;

    @Value("${app.firebase.messaging-sender-id:}")
    private String firebaseMessagingSenderId;

    @Value("${app.firebase.app-id:}")
    private String firebaseAppId;

    public ApiController(BusDao busDao, RouteDao routeDao, LocationDao locationDao, TripDao tripDao,
            HaversineService haversineService, LiveLocationStreamService liveLocationStreamService,
            RoutingService routingService, ReverseGeocodingService reverseGeocodingService,
            AdminAuthService adminAuthService, DynamicRoutingService dynamicRoutingService,
            GoogleMapsService googleMapsService) {
        this.busDao = busDao;
        this.routeDao = routeDao;
        this.locationDao = locationDao;
        this.tripDao = tripDao;
        this.haversineService = haversineService;
        this.liveLocationStreamService = liveLocationStreamService;
        this.routingService = routingService;
        this.reverseGeocodingService = reverseGeocodingService;
        this.adminAuthService = adminAuthService;
        this.dynamicRoutingService = dynamicRoutingService;
        this.googleMapsService = googleMapsService;
    }

    @GetMapping("/admin/active-fleet-locations")
    public ResponseEntity<Map<String, Object>> getActiveFleetLocations(HttpSession session) {
        if (adminAuthService.requireActiveAdmin(session) == null) {
            return ResponseEntity.status(403).body(Map.of("success", false, "error", "Access denied: Active Admin authorization required."));
        }
        Map<String, Object> resp = new HashMap<>();
        List<Trip> activeTrips = tripDao.findAllActiveTrips();
        List<Map<String, Object>> fleet = new ArrayList<>();

        for (Trip t : activeTrips) {
            BusLocation loc = locationDao.findLatestLocationByBusId(t.getBusId());
            Map<String, Object> item = new HashMap<>();
            item.put("trip_id", t.getId());
            item.put("bus_id", t.getBusId());
            item.put("bus_number", t.getBusNumber());
            item.put("bus_name", t.getBusName());
            item.put("driver_name", t.getDriverName());
            item.put("driver_phone", t.getDriverPhone());
            item.put("route_id", t.getRouteId());
            item.put("route_name", t.getRouteName());

            if (loc != null) {
                item.put("has_location", true);
                item.put("latitude", loc.getLatitude());
                item.put("longitude", loc.getLongitude());
                item.put("accuracy", loc.getAccuracy());
                item.put("speed", loc.getSpeed());
                item.put("heading", loc.getHeading());
                item.put("timestamp", loc.getTimestamp() != null ? loc.getTimestamp().toString() : null);
                item.put("updated_at_ms", loc.getTimestamp() != null ? Timestamp.valueOf(loc.getTimestamp()).getTime() : null);
                item.put("time_ago", loc.getTimeAgo());
                item.put("is_stale", loc.getIsStale());
                List<BusStop> stops = t.getRouteId() != null ? routeDao.findStopsByRouteId(t.getRouteId()) : List.of();
                double routeDevKm = routingService.calculateMinRouteDistanceKm(
                        loc.getLatitude().doubleValue(), loc.getLongitude().doubleValue(), stops);
                item.put("off_route", routeDevKm > 1.0);
                item.put("off_route_km", routeDevKm);
            } else {
                item.put("has_location", false);
            }
            fleet.add(item);
        }

        resp.put("success", true);
        resp.put("count", fleet.size());
        resp.put("fleet", fleet);
        return ResponseEntity.ok(resp);
    }

    @GetMapping("/buses")
    public ResponseEntity<Map<String, Object>> getBuses() {
        Map<String, Object> resp = new HashMap<>();
        List<Bus> buses = busDao.findAllBuses(null);
        for (Bus b : buses) {
            if (b.getActiveTripId() != null) {
                BusLocation latest = locationDao.findLatestLocationByTripId(b.getActiveTripId(), b.getId());
                if (latest != null && latest.getTimestamp() != null) {
                    b.setHasLiveGps(true);
                    b.setGpsStale(Boolean.TRUE.equals(latest.getIsStale()));
                    b.setLastGpsTimestampMs(Timestamp.valueOf(latest.getTimestamp()).getTime());
                    long ageSec = Math.max(0L, java.time.Duration.between(
                            latest.getTimestamp(), java.time.LocalDateTime.now()).getSeconds());
                    b.setGpsAgeSeconds(ageSec);
                } else {
                    b.setHasLiveGps(false);
                    b.setGpsStale(true);
                }
            }
        }
        resp.put("success", true);
        resp.put("count", buses.size());
        resp.put("buses", buses);
        return ResponseEntity.ok(resp);
    }

    @GetMapping("/buses/{id}")
    public ResponseEntity<Map<String, Object>> getBus(@PathVariable("id") int id) {
        Map<String, Object> resp = new HashMap<>();
        Bus bus = busDao.findById(id);
        if (bus == null) {
            resp.put("success", false);
            resp.put("error", "Bus not found.");
            return ResponseEntity.status(404).body(resp);
        }
        resp.put("success", true);
        resp.put("bus", bus);
        return ResponseEntity.ok(resp);
    }

    @GetMapping("/buses/{id}/location")
    public ResponseEntity<Map<String, Object>> getBusLocation(
            @PathVariable("id") int id,
            @RequestParam(value = "route_id", required = false) Integer requestedRouteId) {
        Map<String, Object> resp = new HashMap<>();
        Bus bus = busDao.findById(id);
        if (bus == null) {
            resp.put("success", false);
            resp.put("error", "Bus not found.");
            return ResponseEntity.status(404).body(resp);
        }

        // Only return live tracking if there is an active trip ongoing
        if (bus.getActiveTripId() == null) {
            resp.put("success", true);
            resp.put("location_available", false);
            resp.put("message", "This bus is currently idle and not on an active trip.");
            String assignedDriverName = "Not Assigned";
            String assignedDriverPhone = "";
            String assignedRouteName = null;
            if (bus.getAssignedRouteId() != null) {
                Route assignedRoute = routeDao.findById(bus.getAssignedRouteId());
                if (assignedRoute != null) {
                    assignedRouteName = assignedRoute.getRouteName();
                    if (assignedRoute.getAssignedDriverName() != null && !assignedRoute.getAssignedDriverName().isBlank()) {
                        assignedDriverName = assignedRoute.getAssignedDriverName();
                        assignedDriverPhone = assignedRoute.getAssignedDriverPhone() != null ? assignedRoute.getAssignedDriverPhone() : "";
                    }
                }
            }
            Map<String, Object> busInfo = new HashMap<>();
            busInfo.put("id", bus.getId());
            busInfo.put("bus_number", bus.getBusNumber());
            busInfo.put("bus_name", bus.getBusName());
            busInfo.put("is_active_trip", false);
            busInfo.put("route_id", bus.getAssignedRouteId());
            busInfo.put("route_name", assignedRouteName);
            busInfo.put("driver_name", assignedDriverName);
            busInfo.put("driver_phone", assignedDriverPhone);
            resp.put("bus", busInfo);
            return ResponseEntity.ok(resp);
        }

        BusLocation loc = locationDao.findLatestLocationByTripId(bus.getActiveTripId(), id);
        if (loc == null) {
            loc = locationDao.findLatestLocationByBusId(id);
        }
        if (loc == null) {
            resp.put("success", true);
            resp.put("location_available", false);
            resp.put("message", "Location unavailable. Driver has not started broadcasting GPS yet.");
            Map<String, Object> busInfo = new HashMap<>();
            busInfo.put("id", bus.getId());
            busInfo.put("bus_number", bus.getBusNumber());
            busInfo.put("bus_name", bus.getBusName());
            busInfo.put("is_active_trip", true);
            busInfo.put("route_id", bus.getActiveRouteId());
            busInfo.put("route_name", bus.getActiveRouteName());
            busInfo.put("driver_name", bus.getActiveDriverName() != null ? bus.getActiveDriverName() : "Not Assigned");
            busInfo.put("driver_phone", bus.getActiveDriverPhone() != null ? bus.getActiveDriverPhone() : "");
            resp.put("bus", busInfo);
            return ResponseEntity.ok(resp);
        }

        resp.put("success", true);
        resp.put("location_available", true);

        Integer effectiveRouteId = (bus.getActiveRouteId() != null) ? bus.getActiveRouteId() : requestedRouteId;
        boolean routeMatched = (bus.getActiveRouteId() != null) || (requestedRouteId == null) || requestedRouteId.equals(bus.getActiveRouteId());
        Route effectiveRoute = effectiveRouteId != null ? routeDao.findById(effectiveRouteId) : null;
        if (effectiveRoute != null) {
            try {
                effectiveRoute = dynamicRoutingService.ensureOriginalRouteGeometry(effectiveRoute);
            } catch (Exception ignored) {}
        }
        List<BusStop> scheduledStops = (effectiveRoute != null && effectiveRoute.getStops() != null)
                ? effectiveRoute.getStops()
                : (effectiveRouteId != null ? routeDao.findStopsByRouteId(effectiveRouteId) : List.of());

        Trip activeTrip = bus.getActiveTripId() != null ? tripDao.findById(bus.getActiveTripId()) : tripDao.findById(loc.getTripId());
        String deviationStatus = (activeTrip != null) ? activeTrip.getRouteDeviationStatus() : "ON_ROUTE";
        int routeVersion = (activeTrip != null) ? activeTrip.getRouteVersion() : 1;

        double busLat = loc.getLatitude().doubleValue();
        double busLon = loc.getLongitude().doubleValue();
        Double accMeters = loc.getAccuracy() != null ? loc.getAccuracy().doubleValue() : null;
        RoutingService.RouteAnalysis routeAnalysis = routingService.analyzeRouteProgress(busLat, busLon, accMeters, scheduledStops);

        double offRoadKm = effectiveRoute != null
                ? routingService.calculateMinDistanceToGeometryKm(busLat, busLon, effectiveRoute.getOriginalRouteGeometry(), scheduledStops)
                : routeAnalysis.offRouteKm;

        boolean isRerouted = "REROUTED".equalsIgnoreCase(deviationStatus);
        boolean isRoutingUnavailable = "ROUTING_UNAVAILABLE".equalsIgnoreCase(deviationStatus);
        boolean isDeviatedStatus = isRerouted || isRoutingUnavailable || "DEVIATED".equalsIgnoreCase(deviationStatus);
        boolean outsideScheduledRoute = !routeMatched || isDeviatedStatus;

        // Resolve next required predefined stop (honoring Admin/trip override, else sequence progress)
        BusStop nextRequiredStop = null;
        if (activeTrip != null && activeTrip.getNextRequiredStopId() != null) {
            for (BusStop s : scheduledStops) {
                if (s.getId() != null && s.getId().equals(activeTrip.getNextRequiredStopId())) {
                    nextRequiredStop = s;
                    break;
                }
            }
        }
        if (nextRequiredStop == null) {
            nextRequiredStop = routeAnalysis.nextStop;
        }
        if (nextRequiredStop == null && !scheduledStops.isEmpty()) {
            double bestD = Double.MAX_VALUE;
            for (BusStop s : scheduledStops) {
                if (s.getLatitude() == null || s.getLongitude() == null) continue;
                double d = haversineService.calculateDistance(busLat, busLon, s.getLatitude().doubleValue(), s.getLongitude().doubleValue());
                if (d < bestD) { bestD = d; nextRequiredStop = s; }
            }
        }

        List<double[]> originalGeom = effectiveRoute != null
                ? routingService.parseLatLonGeometryJson(effectiveRoute.getOriginalRouteGeometry())
                : List.of();
        List<double[]> activeGeom = (isRerouted && activeTrip != null)
                ? routingService.parseLatLonGeometryJson(activeTrip.getActiveRouteGeometry())
                : List.of();

        Map<String, Object> locationMap = new HashMap<>();
        locationMap.put("latitude", loc.getLatitude());
        locationMap.put("longitude", loc.getLongitude());
        locationMap.put("accuracy", loc.getAccuracy());
        locationMap.put("speed", loc.getSpeed() != null ? loc.getSpeed() : BigDecimal.ZERO);
        locationMap.put("heading", loc.getHeading() != null ? loc.getHeading() : BigDecimal.ZERO);
        locationMap.put("timestamp", loc.getTimestamp() != null ? loc.getTimestamp().toString() : null);
        locationMap.put("updated_at_ms", loc.getTimestamp() != null ? Timestamp.valueOf(loc.getTimestamp()).getTime() : null);
        locationMap.put("last_gps_update", activeTrip != null && activeTrip.getLastGpsUpdate() != null ? activeTrip.getLastGpsUpdate().toString() : null);
        locationMap.put("time_ago", loc.getTimeAgo() != null ? loc.getTimeAgo() : "just now");
        locationMap.put("is_stale", Boolean.TRUE.equals(loc.getIsStale()));
        locationMap.put("off_route", outsideScheduledRoute);
        locationMap.put("outside_scheduled_route", outsideScheduledRoute);
        locationMap.put("is_rerouted", isRerouted);
        locationMap.put("routing_unavailable", isRoutingUnavailable);
        locationMap.put("off_route_km", offRoadKm);
        locationMap.put("route_version", routeVersion);
        locationMap.put("route_deviation_status", deviationStatus);
        locationMap.put("consecutive_off_route", activeTrip != null ? activeTrip.getConsecutiveOffRoute() : 0);
        locationMap.put("reroute_reason", activeTrip != null ? activeTrip.getRerouteReason() : null);
        locationMap.put("route_status", !routeMatched ? "OUTSIDE_SCHEDULED_ROUTE" : deviationStatus);
        locationMap.put("route_matched", routeMatched);
        locationMap.put("scheduled_route_id", effectiveRouteId);
        locationMap.put("original_route_geometry", originalGeom);
        locationMap.put("active_route_geometry", activeGeom);

        if (routeMatched && nextRequiredStop != null) {
            double nextStopDist = BigDecimal.valueOf(haversineService.calculateDistance(
                    busLat, busLon, nextRequiredStop.getLatitude().doubleValue(), nextRequiredStop.getLongitude().doubleValue()))
                    .setScale(2, java.math.RoundingMode.HALF_UP).doubleValue();
            locationMap.put("progress_percent", isDeviatedStatus ? null : routeAnalysis.progressPercent);
            locationMap.put("next_stop_id", nextRequiredStop.getId());
            locationMap.put("next_stop_name", nextRequiredStop.getStopName());
            locationMap.put("next_stop_order", nextRequiredStop.getStopOrder());
            locationMap.put("next_stop_distance_km", nextStopDist);
        } else {
            locationMap.put("progress_percent", null);
            locationMap.put("next_stop_id", null);
            locationMap.put("next_stop_name", null);
            locationMap.put("next_stop_order", null);
            locationMap.put("next_stop_distance_km", null);
        }
        resp.put("location", locationMap);
        resp.put("bus_location", locationMap);

        Map<String, Object> tripMap = new HashMap<>();
        tripMap.put("id", loc.getTripId());
        tripMap.put("route_id", loc.getRouteId());
        tripMap.put("route_name", loc.getRouteName() != null ? loc.getRouteName() : "PESITM Route");
        tripMap.put("route_version", routeVersion);
        tripMap.put("route_deviation_status", deviationStatus);
        tripMap.put("reroute_reason", activeTrip != null ? activeTrip.getRerouteReason() : null);
        tripMap.put("driver_name", loc.getDriverName() != null ? loc.getDriverName() : (bus.getActiveDriverName() != null ? bus.getActiveDriverName() : "Assigned Driver"));
        tripMap.put("driver_phone", loc.getDriverPhone() != null ? loc.getDriverPhone() : (bus.getActiveDriverPhone() != null ? bus.getActiveDriverPhone() : ""));
        tripMap.put("bus_number", bus.getBusNumber());
        tripMap.put("bus_name", bus.getBusName());
        resp.put("trip", tripMap);
        resp.put("route_changes", activeTrip != null ? tripDao.findRouteChangesByTripId(activeTrip.getId()) : List.of());

        return ResponseEntity.ok(resp);
    }

    @GetMapping("/buses/{id}/stops")
    public ResponseEntity<Map<String, Object>> getBusStops(@PathVariable("id") int id) {
        Map<String, Object> resp = new HashMap<>();
        Bus bus = busDao.findById(id);
        if (bus == null) {
            resp.put("success", false);
            resp.put("error", "Bus not found.");
            return ResponseEntity.status(404).body(resp);
        }

        Integer routeId = bus.getActiveRouteId();
        if (routeId == null) {
            resp.put("success", true);
            resp.put("has_active_route", false);
            resp.put("message", "This bus is currently not on an active route.");
            resp.put("stops", List.of());
            return ResponseEntity.ok(resp);
        }

        List<BusStop> stops = routeDao.findStopsByRouteId(routeId);
        resp.put("success", true);
        resp.put("has_active_route", true);
        resp.put("route_id", routeId);
        resp.put("route_name", bus.getActiveRouteName());
        resp.put("stops", stops);
        return ResponseEntity.ok(resp);
    }

    @GetMapping("/routes")
    public ResponseEntity<Map<String, Object>> getRoutes() {
        Map<String, Object> resp = new HashMap<>();
        List<Route> routes = routeDao.findAllRoutes();
        resp.put("success", true);
        resp.put("routes", routes);
        return ResponseEntity.ok(resp);
    }

    @GetMapping("/routes/{id}")
    public ResponseEntity<Map<String, Object>> getRouteById(@PathVariable("id") int id) {
        Map<String, Object> resp = new HashMap<>();
        Route route = routeDao.findById(id);
        if (route == null) {
            resp.put("success", false);
            resp.put("error", "Route not found");
            return ResponseEntity.status(404).body(resp);
        }
        resp.put("success", true);
        resp.put("route", route);
        return ResponseEntity.ok(resp);
    }

    @GetMapping("/routes/{id}/stops")
    public ResponseEntity<Map<String, Object>> getRouteStops(@PathVariable("id") int id) {
        Map<String, Object> resp = new HashMap<>();
        List<BusStop> stops = routeDao.findStopsByRouteId(id);
        resp.put("success", true);
        resp.put("stops", stops);
        return ResponseEntity.ok(resp);
    }

    @GetMapping("/stops/catalog")
    public ResponseEntity<Map<String, Object>> searchCatalogStops(@RequestParam(value = "q", defaultValue = "") String query) {
        Map<String, Object> resp = new HashMap<>();
        try {
            List<Map<String, Object>> stops = routeDao.searchCatalogStops(query);
            resp.put("success", true);
            resp.put("stops", stops);
            return ResponseEntity.ok(resp);
        } catch (Exception e) {
            resp.put("success", false);
            resp.put("stops", List.of());
            resp.put("error", e.getMessage());
            return ResponseEntity.ok(resp);
        }
    }

    @PostMapping("/admin/routes")
    public ResponseEntity<Map<String, Object>> createRouteApi(@RequestBody Map<String, Object> payload, HttpSession session) {
        if (adminAuthService.requireActiveAdmin(session) == null) {
            return ResponseEntity.status(403).body(Map.of("success", false, "error", "Access denied: Active Admin authorization required."));
        }
        Map<String, Object> resp = new HashMap<>();
        try {
            String routeName = (String) payload.get("route_name");
            String startingPoint = (String) payload.getOrDefault("starting_point", payload.get("source"));
            String destination = (String) payload.get("destination");
            String depTime = (String) payload.getOrDefault("departure_time", "08:00 AM");
            String arrTime = (String) payload.getOrDefault("estimated_arrival_time", "09:00 AM");
            String status = (String) payload.getOrDefault("status", "active");
            Integer busId = payload.get("assigned_bus_id") != null ? Integer.valueOf(payload.get("assigned_bus_id").toString()) : null;
            Integer driverId = payload.get("assigned_driver_id") != null ? Integer.valueOf(payload.get("assigned_driver_id").toString()) : null;
            String desc = (String) payload.get("description");
            BigDecimal dist = payload.get("total_distance_km") != null ? new BigDecimal(payload.get("total_distance_km").toString()) : BigDecimal.ZERO;
            String category = (String) payload.getOrDefault("category", "college");

            int routeId = routeDao.createRoute(routeName, startingPoint, destination, depTime, arrTime, status, busId, driverId, desc, dist, category);

            // Handle multiple stops if provided in payload
            if (payload.get("stops") instanceof List<?> stopList) {
                for (int i = 0; i < stopList.size(); i++) {
                    if (stopList.get(i) instanceof Map<?, ?> sm) {
                        String sName = (String) sm.get("stop_name");
                        BigDecimal lat = new BigDecimal(sm.get("latitude").toString());
                        BigDecimal lon = new BigDecimal(sm.get("longitude").toString());
                        Integer sOrder = sm.get("stop_order") != null ? Integer.valueOf(sm.get("stop_order").toString()) : (i + 1);
                        routeDao.createStop(routeId, sName, lat, lon, sOrder);
                    }
                }
            }

            resp.put("success", true);
            resp.put("route_id", routeId);
            resp.put("message", "Route created successfully.");
            return ResponseEntity.ok(resp);
        } catch (Exception e) {
            resp.put("success", false);
            resp.put("error", e.getMessage());
            return ResponseEntity.badRequest().body(resp);
        }
    }

    @PutMapping("/admin/routes/{id}")
    public ResponseEntity<Map<String, Object>> updateRouteApi(@PathVariable("id") int id, @RequestBody Map<String, Object> payload, HttpSession session) {
        if (adminAuthService.requireActiveAdmin(session) == null) {
            return ResponseEntity.status(403).body(Map.of("success", false, "error", "Access denied: Active Admin authorization required."));
        }
        Map<String, Object> resp = new HashMap<>();
        try {
            String routeName = (String) payload.get("route_name");
            String startingPoint = (String) payload.getOrDefault("starting_point", payload.get("source"));
            String destination = (String) payload.get("destination");
            String depTime = (String) payload.getOrDefault("departure_time", "08:00 AM");
            String arrTime = (String) payload.getOrDefault("estimated_arrival_time", "09:00 AM");
            String status = (String) payload.getOrDefault("status", "active");
            Integer busId = payload.get("assigned_bus_id") != null ? Integer.valueOf(payload.get("assigned_bus_id").toString()) : null;
            Integer driverId = payload.get("assigned_driver_id") != null ? Integer.valueOf(payload.get("assigned_driver_id").toString()) : null;
            String desc = (String) payload.get("description");
            BigDecimal dist = payload.get("total_distance_km") != null ? new BigDecimal(payload.get("total_distance_km").toString()) : BigDecimal.ZERO;
            String category = (String) payload.getOrDefault("category", "college");

            routeDao.updateRoute(id, routeName, startingPoint, destination, depTime, arrTime, status, busId, driverId, desc, dist, category);

            resp.put("success", true);
            resp.put("message", "Route updated successfully.");
            return ResponseEntity.ok(resp);
        } catch (Exception e) {
            resp.put("success", false);
            resp.put("error", e.getMessage());
            return ResponseEntity.badRequest().body(resp);
        }
    }

    @DeleteMapping("/admin/routes/{id}")
    public ResponseEntity<Map<String, Object>> deleteRouteApi(@PathVariable("id") int id, HttpSession session) {
        if (adminAuthService.requireActiveAdmin(session) == null) {
            return ResponseEntity.status(403).body(Map.of("success", false, "error", "Access denied: Active Admin authorization required."));
        }
        Map<String, Object> resp = new HashMap<>();
        try {
            routeDao.deleteRoute(id);
            resp.put("success", true);
            resp.put("message", "Route deleted successfully.");
            return ResponseEntity.ok(resp);
        } catch (Exception e) {
            resp.put("success", false);
            resp.put("error", e.getMessage());
            return ResponseEntity.badRequest().body(resp);
        }
    }

    @PostMapping("/admin/routes/{id}/toggle-status")
    public ResponseEntity<Map<String, Object>> toggleRouteStatusApi(@PathVariable("id") int id, HttpSession session) {
        if (adminAuthService.requireActiveAdmin(session) == null) {
            return ResponseEntity.status(403).body(Map.of("success", false, "error", "Access denied: Active Admin authorization required."));
        }
        Map<String, Object> resp = new HashMap<>();
        try {
            routeDao.toggleRouteStatus(id);
            Route updated = routeDao.findById(id);
            resp.put("success", true);
            resp.put("status", updated != null ? updated.getStatus() : "unknown");
            resp.put("message", "Route status toggled successfully.");
            return ResponseEntity.ok(resp);
        } catch (Exception e) {
            resp.put("success", false);
            resp.put("error", e.getMessage());
            return ResponseEntity.badRequest().body(resp);
        }
    }

    @GetMapping("/eta")
    public ResponseEntity<Map<String, Object>> getEta(
            @RequestParam("bus_id") int busId,
            @RequestParam("stop_id") int stopId,
            @RequestParam(value = "route_id", required = false) Integer requestedRouteId) {
        Map<String, Object> resp = new HashMap<>();

        Bus bus = busDao.findById(busId);
        if (bus == null) {
            resp.put("success", false);
            resp.put("error", "Bus not found.");
            return ResponseEntity.status(404).body(resp);
        }

        if (bus.getActiveTripId() == null) {
            resp.put("success", true);
            resp.put("location_available", false);
            resp.put("message", "Cannot calculate ETA because bus is currently not on an active trip.");
            return ResponseEntity.ok(resp);
        }

        BusStop stop = routeDao.findStopById(stopId);
        if (stop == null) {
            resp.put("success", false);
            resp.put("error", "Bus stop not found.");
            return ResponseEntity.status(404).body(resp);
        }

        BusLocation loc = locationDao.findLatestLocationByTripId(bus.getActiveTripId(), busId);
        if (loc == null) {
            loc = locationDao.findLatestLocationByBusId(busId);
        }
        if (loc == null) {
            resp.put("success", true);
            resp.put("location_available", false);
            resp.put("message", "Cannot calculate ETA because bus location is currently unavailable.");
            return ResponseEntity.ok(resp);
        }

        double busLat = loc.getLatitude().doubleValue();
        double busLon = loc.getLongitude().doubleValue();
        double stopLat = stop.getLatitude().doubleValue();
        double stopLon = stop.getLongitude().doubleValue();

        Integer effectiveRouteId = (bus.getActiveRouteId() != null) ? bus.getActiveRouteId() : requestedRouteId;
        boolean routeMatched = (bus.getActiveRouteId() != null) || (requestedRouteId == null) || requestedRouteId.equals(bus.getActiveRouteId());
        boolean stopBelongsToRoute = (effectiveRouteId == null) || effectiveRouteId.equals(stop.getRouteId());
        List<BusStop> routeStops = effectiveRouteId != null ? routeDao.findStopsByRouteId(effectiveRouteId) : List.of();
        Double accParam = loc.getAccuracy() != null ? loc.getAccuracy().doubleValue() : 30.0;
        RoutingService.RouteAnalysis analysis = routingService.analyzeRouteProgress(busLat, busLon, accParam, routeStops);

        Trip activeTrip = bus.getActiveTripId() != null ? tripDao.findById(bus.getActiveTripId()) : tripDao.findById(loc.getTripId());
        String deviationStatus = (activeTrip != null) ? activeTrip.getRouteDeviationStatus() : "ON_ROUTE";
        boolean isRerouted = "REROUTED".equalsIgnoreCase(deviationStatus);
        boolean isRoutingUnavailable = "ROUTING_UNAVAILABLE".equalsIgnoreCase(deviationStatus);
        boolean isOffOrDiverted = "DEVIATED".equalsIgnoreCase(deviationStatus);
        boolean outsideScheduledRoute = !routeMatched || !stopBelongsToRoute || isOffOrDiverted;

        Map<String, Object> busLoc = new HashMap<>();
        busLoc.put("latitude", loc.getLatitude());
        busLoc.put("longitude", loc.getLongitude());
        busLoc.put("speed", loc.getSpeed() != null ? loc.getSpeed() : BigDecimal.ZERO);
        busLoc.put("timestamp", loc.getTimestamp() != null ? loc.getTimestamp().toString() : null);
        busLoc.put("updated_at_ms", loc.getTimestamp() != null ? Timestamp.valueOf(loc.getTimestamp()).getTime() : null);
        busLoc.put("time_ago", loc.getTimeAgo() != null ? loc.getTimeAgo() : "just now");

        Map<String, Object> stopInfo = new HashMap<>();
        stopInfo.put("id", stop.getId());
        stopInfo.put("name", stop.getStopName());
        stopInfo.put("stop_name", stop.getStopName());
        stopInfo.put("stop_order", stop.getStopOrder());
        stopInfo.put("route_id", stop.getRouteId());
        stopInfo.put("latitude", stop.getLatitude());
        stopInfo.put("longitude", stop.getLongitude());

        resp.put("success", true);
        resp.put("location_available", true);
        resp.put("accuracy", loc.getAccuracy());
        resp.put("time_ago", loc.getTimeAgo());
        resp.put("is_stale", loc.getIsStale());
        resp.put("route_id", effectiveRouteId);
        resp.put("active_trip_id", bus.getActiveTripId());
        resp.put("active_route_id", bus.getActiveRouteId());
        resp.put("route_version", activeTrip != null ? activeTrip.getRouteVersion() : 1);
        resp.put("route_deviation_status", deviationStatus);
        resp.put("route_matched", routeMatched);
        resp.put("stop_matched", stopBelongsToRoute);
        resp.put("off_route", outsideScheduledRoute);
        resp.put("outside_scheduled_route", outsideScheduledRoute);
        resp.put("is_rerouted", isRerouted);
        resp.put("off_route_km", analysis.offRouteKm);
        resp.put("route_status", (!routeMatched || !stopBelongsToRoute) ? "OUTSIDE_SCHEDULED_ROUTE" : deviationStatus);
        resp.put("bus_location", busLoc);
        resp.put("location", busLoc);
        resp.put("stop", stopInfo);

        if (!routeMatched || !stopBelongsToRoute) {
            resp.put("eta_available", false);
            resp.put("distance_km", null);
            resp.put("straight_distance_km", null);
            resp.put("distance_source", "outside_scheduled_route");
            resp.put("minutes", null);
            resp.put("eta_text", "Outside Scheduled Route");
            resp.put("is_arrived", false);
            resp.put("is_passed", false);
            resp.put("label", "Outside Scheduled Route");
            resp.put("message", "Selected stop does not belong to the active scheduled route.");
            return ResponseEntity.ok(resp);
        }

        if (isRoutingUnavailable) {
            resp.put("eta_available", false);
            resp.put("distance_km", null);
            resp.put("straight_distance_km", null);
            resp.put("distance_source", "routing_unavailable");
            resp.put("minutes", null);
            resp.put("eta_text", "ETA unavailable");
            resp.put("is_arrived", false);
            resp.put("is_passed", false);
            resp.put("label", "ETA unavailable");
            resp.put("message", "Routing service unavailable while bus is diverted. Live bus GPS continues.");
            return ResponseEntity.ok(resp);
        }

        int targetIdx = -1;
        for (int i = 0; i < routeStops.size(); i++) {
            if (routeStops.get(i).getId() != null && routeStops.get(i).getId().equals(stop.getId())) {
                targetIdx = i;
                break;
            }
        }

        double straightKm = haversineService.calculateDistance(busLat, busLon, stopLat, stopLon);
        double arrivalThresholdKm = Math.max(0.05, Math.min(0.12, (accParam * 1.2) / 1000.0));
        boolean arrived = straightKm <= arrivalThresholdKm;

        if (isRerouted) {
            if (arrived) {
                resp.put("eta_available", true);
                resp.put("distance_km", straightKm);
                resp.put("straight_distance_km", straightKm);
                resp.put("distance_source", "direct_proximity");
                resp.put("minutes", 0);
                resp.put("eta_text", "Arrived at stop");
                resp.put("is_arrived", true);
                resp.put("is_passed", false);
                return ResponseEntity.ok(resp);
            }
            // Compute road ETA from current GPS through remaining required stops up to target stop
            int startStopIdx = 0;
            if (activeTrip != null && activeTrip.getNextRequiredStopId() != null) {
                for (int i = 0; i < routeStops.size(); i++) {
                    if (routeStops.get(i).getId().equals(activeTrip.getNextRequiredStopId())) {
                        startStopIdx = i;
                        break;
                    }
                }
            }
            if (targetIdx >= 0 && targetIdx < startStopIdx) {
                resp.put("eta_available", true);
                resp.put("distance_km", 0.0);
                resp.put("minutes", 0);
                resp.put("eta_text", "Departed stop");
                resp.put("is_arrived", false);
                resp.put("is_passed", true);
                return ResponseEntity.ok(resp);
            }
            List<double[]> rerouteWps = new ArrayList<>();
            rerouteWps.add(new double[]{busLat, busLon});
            int endIdx = targetIdx >= startStopIdx ? targetIdx : startStopIdx;
            for (int i = startStopIdx; i <= endIdx && i < routeStops.size(); i++) {
                BusStop rs = routeStops.get(i);
                rerouteWps.add(new double[]{rs.getLatitude().doubleValue(), rs.getLongitude().doubleValue()});
            }
            RoutingService.RoadPathResult rerouteEst = routingService.fetchRoadRouteGeometry(rerouteWps);
            if (!rerouteEst.success) {
                resp.put("eta_available", false);
                resp.put("distance_km", null);
                resp.put("minutes", null);
                resp.put("distance_source", "routing_unavailable");
                resp.put("eta_text", "ETA unavailable");
                resp.put("is_arrived", false);
                resp.put("is_passed", false);
                return ResponseEntity.ok(resp);
            }
            Double liveSpeed = loc.getSpeed() != null ? loc.getSpeed().doubleValue() : null;
            int mins = (int) Math.max(1, Math.round(rerouteEst.totalDurationMinutes));
            if (liveSpeed != null && liveSpeed > 5.0) {
                double liveMins = (rerouteEst.totalDistanceKm / liveSpeed) * 60.0;
                mins = (int) Math.max(1, Math.round(rerouteEst.totalDurationMinutes * 0.6 + liveMins * 0.4));
            }
            resp.put("eta_available", true);
            resp.put("distance_km", rerouteEst.totalDistanceKm);
            resp.put("straight_distance_km", straightKm);
            resp.put("distance_source", "osrm_reroute");
            resp.put("minutes", mins);
            resp.put("eta_text", mins < 60 ? mins + " min" + (mins == 1 ? "" : "s") : (mins / 60) + " hr " + (mins % 60) + " min");
            resp.put("is_arrived", false);
            resp.put("is_passed", false);
            return ResponseEntity.ok(resp);
        }

        boolean alreadyPassed = (targetIdx >= 0 && analysis.nextStopIdx > targetIdx && !arrived);

        if (alreadyPassed) {
            resp.put("eta_available", true);
            resp.put("distance_km", 0.0);
            resp.put("straight_distance_km", straightKm);
            resp.put("distance_source", "route_sequence");
            resp.put("arrival_threshold_m", Math.round(arrivalThresholdKm * 1000.0));
            resp.put("minutes", 0);
            resp.put("eta_text", "Departed stop");
            resp.put("is_arrived", false);
            resp.put("is_passed", true);
            resp.put("progress_percent", analysis.progressPercent);
            resp.put("label", "Already Departed");
            return ResponseEntity.ok(resp);
        }

        double roadDistanceKm;
        String distSource;
        Double liveSpeed = loc.getSpeed() != null ? loc.getSpeed().doubleValue() : null;
        RoutingService.RoadEstimate directRoad = routingService.calculateRoadEstimate(busLat, busLon, stopLat, stopLon);
        if (arrived) {
            roadDistanceKm = straightKm;
            distSource = "direct_proximity";
        } else if (targetIdx > analysis.nextStopIdx && analysis.nextStopIdx >= 0) {
            roadDistanceKm = routingService.calculateScheduledRemainingDistanceKm(
                    busLat, busLon, routeStops, analysis.nextStopIdx, targetIdx);
            distSource = "scheduled_route_sequence";
        } else {
            roadDistanceKm = Math.max(straightKm, directRoad.distanceKm);
            distSource = directRoad.source;
        }

        Map<String, Object> etaResult = haversineService.calculateEta(roadDistanceKm, liveSpeed);
        if (arrived) {
            etaResult.put("minutes", 0);
            etaResult.put("eta_text", "Arrived at stop");
            etaResult.put("is_arrived", true);
        } else if ("osrm_road".equals(distSource) && targetIdx == analysis.nextStopIdx) {
            int mins;
            if (liveSpeed != null && liveSpeed > 5.0) {
                double liveMinutes = (roadDistanceKm / liveSpeed) * 60.0;
                mins = (int) Math.max(1, Math.round(directRoad.durationMinutes * 0.6 + liveMinutes * 0.4));
            } else {
                mins = (int) Math.max(1, Math.round(directRoad.durationMinutes));
            }
            etaResult.put("minutes", mins);
            etaResult.put("eta_text", mins < 60
                    ? mins + " min" + (mins == 1 ? "" : "s")
                    : (mins / 60) + " hr " + (mins % 60) + " min" + ((mins % 60) == 1 ? "" : "s"));
            etaResult.put("is_arrived", false);
        }

        resp.put("eta_available", true);
        resp.put("distance_km", roadDistanceKm);
        resp.put("straight_distance_km", straightKm);
        resp.put("distance_source", distSource);
        resp.put("arrival_threshold_m", Math.round(arrivalThresholdKm * 1000.0));
        resp.put("minutes", etaResult.get("minutes"));
        resp.put("eta_text", etaResult.get("eta_text"));
        resp.put("is_arrived", etaResult.get("is_arrived"));
        resp.put("is_passed", false);
        resp.put("progress_percent", analysis.progressPercent);
        resp.put("label", "osrm_road".equals(distSource) ? "Road Route ETA" : "Scheduled Route ETA");

        return ResponseEntity.ok(resp);
    }

    @GetMapping("/routes/resolve-stops")
    public ResponseEntity<Map<String, Object>> resolveRouteStops(
            @RequestParam(value = "start", defaultValue = "") String start,
            @RequestParam(value = "dest", defaultValue = "") String dest) {
        Map<String, Object> resolved = routeDao.resolveStopsBetweenEndpoints(start, dest);
        resolved.put("success", true);
        return ResponseEntity.ok(resolved);
    }

    @GetMapping("/firebase-config")
    public ResponseEntity<Map<String, Object>> getFirebaseConfig() {
        boolean configured = firebaseDatabaseUrl != null && !firebaseDatabaseUrl.isBlank()
                && firebaseApiKey != null && !firebaseApiKey.isBlank();
        Map<String, Object> config = new HashMap<>();
        config.put("apiKey", firebaseApiKey);
        config.put("authDomain", firebaseAuthDomain);
        config.put("databaseURL", firebaseDatabaseUrl);
        config.put("projectId", firebaseProjectId);
        config.put("messagingSenderId", firebaseMessagingSenderId);
        config.put("appId", firebaseAppId);

        Map<String, Object> resp = new HashMap<>();
        resp.put("configured", configured);
        resp.put("config", config);
        return ResponseEntity.ok(resp);
    }

    @GetMapping(value = "/live-locations/stream", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public SseEmitter streamLiveLocations(jakarta.servlet.http.HttpServletResponse response) {
        response.setHeader("Cache-Control", "no-cache, no-transform");
        response.setHeader("X-Accel-Buffering", "no");
        return liveLocationStreamService.subscribe();
    }

    @GetMapping("/geocode/reverse")
    public ResponseEntity<Map<String, Object>> reverseGeocode(
            @RequestParam("lat") double lat,
            @RequestParam("lon") double lon) {
        Map<String, Object> result = reverseGeocodingService.reverseGeocode(lat, lon);
        if (Boolean.FALSE.equals(result.get("success"))) {
            return ResponseEntity.badRequest().body(result);
        }
        return ResponseEntity.ok(result);
    }

    @GetMapping("/geocode/search")
    public ResponseEntity<Map<String, Object>> searchGeocodePlaces(
            @RequestParam(value = "q", defaultValue = "") String query) {
        Map<String, Object> resp = new HashMap<>();
        resp.put("success", true);
        resp.put("places", reverseGeocodingService.searchPlaces(query));
        return ResponseEntity.ok(resp);
    }

    @PostMapping("/stops/custom")
    public ResponseEntity<Map<String, Object>> saveCustomStop(@RequestBody Map<String, Object> payload) {
        Map<String, Object> resp = new HashMap<>();
        String rawName = payload.get("stop_name") != null ? String.valueOf(payload.get("stop_name")).trim() : "";
        if (rawName.length() < 2) {
            resp.put("success", false);
            resp.put("error", "Please enter at least 2 characters for the stop name.");
            return ResponseEntity.badRequest().body(resp);
        }

        // Reuse existing catalog stop if already present (case-insensitive)
        List<Map<String, Object>> existing = routeDao.searchCatalogStops(rawName);
        for (Map<String, Object> row : existing) {
            String rowName = row.get("stop_name") != null ? String.valueOf(row.get("stop_name")).trim() : "";
            if (rowName.equalsIgnoreCase(rawName)) {
                resp.put("success", true);
                resp.put("id", row.get("id"));
                resp.put("stop_name", rowName);
                resp.put("latitude", row.get("latitude"));
                resp.put("longitude", row.get("longitude"));
                resp.put("already_existed", true);
                return ResponseEntity.ok(resp);
            }
        }

        Double lat = null;
        Double lon = null;
        if (payload.get("latitude") != null && payload.get("longitude") != null) {
            try {
                lat = Double.valueOf(payload.get("latitude").toString());
                lon = Double.valueOf(payload.get("longitude").toString());
            } catch (Exception ignored) {
                lat = null;
                lon = null;
            }
        }

        if (lat == null || lon == null || !Double.isFinite(lat) || !Double.isFinite(lon)) {
            List<Map<String, Object>> matches = reverseGeocodingService.searchPlaces(rawName);
            if (!matches.isEmpty()) {
                Object mLat = matches.get(0).get("latitude");
                Object mLon = matches.get(0).get("longitude");
                if (mLat instanceof Number nLat && mLon instanceof Number nLon) {
                    lat = nLat.doubleValue();
                    lon = nLon.doubleValue();
                }
            }
        }

        if (lat == null || lon == null) {
            resp.put("success", false);
            resp.put("error", "Could not locate coordinates for '" + rawName + "'. Select a suggested place or add city/area (e.g. '" + rawName + ", Bhadravathi').");
            return ResponseEntity.badRequest().body(resp);
        }

        Integer id = routeDao.findOrCreateCatalogStop(rawName, BigDecimal.valueOf(lat), BigDecimal.valueOf(lon));
        if (id == null) {
            resp.put("success", false);
            resp.put("error", "Failed to save stop to database.");
            return ResponseEntity.internalServerError().body(resp);
        }

        resp.put("success", true);
        resp.put("id", id);
        resp.put("stop_name", rawName);
        resp.put("latitude", lat);
        resp.put("longitude", lon);
        resp.put("already_existed", false);
        return ResponseEntity.ok(resp);
    }

    // =========================================================================
    // STUDENT GOOGLE MAPS-LIKE DESTINATION SEARCH & DYNAMIC ROUTE ENDPOINTS
    // =========================================================================

    @GetMapping("/student/places/autocomplete")
    public ResponseEntity<Map<String, Object>> studentPlaceAutocomplete(@RequestParam("q") String query) {
        Map<String, Object> resp = new HashMap<>();
        String q = query != null ? query.trim() : "";
        if (q.length() < 2) {
            resp.put("success", true);
            resp.put("predictions", List.of());
            return ResponseEntity.ok(resp);
        }

        List<Map<String, Object>> predictions = new ArrayList<>();
        // Include matching college route stops first as optional suggestions, then Google Places / Nominatim anywhere in India
        try {
            List<Map<String, Object>> catalogMatches = routeDao.searchCatalogStops(q);
            int cap = 0;
            for (Map<String, Object> c : catalogMatches) {
                if (cap >= 3) break;
                predictions.add(Map.of(
                        "place_id", "catalog:" + c.get("id"),
                        "name", String.valueOf(c.get("stop_name")),
                        "subtitle", "Predefined Stop · Shivamogga / Route Corridor",
                        "description", c.get("stop_name") + " (College Route Stop)",
                        "latitude", c.get("latitude"),
                        "longitude", c.get("longitude"),
                        "source", "catalog_stop"
                ));
                cap++;
            }
        } catch (Exception ignored) {}

        predictions.addAll(googleMapsService.autocompletePlaces(q));
        resp.put("success", true);
        resp.put("google_places_enabled", googleMapsService.isGoogleApiConfigured());
        resp.put("predictions", predictions);
        return ResponseEntity.ok(resp);
    }

    @GetMapping("/student/places/details")
    public ResponseEntity<Map<String, Object>> studentPlaceDetails(@RequestParam("place_id") String placeId) {
        Map<String, Object> details = googleMapsService.getPlaceCoordinates(placeId);
        if (details == null) {
            return ResponseEntity.badRequest().body(Map.of("success", false, "error", "Unable to resolve coordinates for destination."));
        }
        Map<String, Object> out = new HashMap<>(details);
        out.put("success", true);
        return ResponseEntity.ok(out);
    }

    @GetMapping("/student/routes/dynamic")
    public ResponseEntity<Map<String, Object>> computeStudentDynamicRoute(
            @RequestParam("bus_id") int busId,
            @RequestParam("dest_lat") double destLat,
            @RequestParam("dest_lon") double destLon,
            @RequestParam(value = "dest_name", required = false) String destName,
            @RequestParam(value = "student_lat", required = false) Double studentLat,
            @RequestParam(value = "student_lon", required = false) Double studentLon) {
        Map<String, Object> resp = new HashMap<>();

        if (!Double.isFinite(destLat) || !Double.isFinite(destLon)
                || destLat < -90.0 || destLat > 90.0 || destLon < -180.0 || destLon > 180.0) {
            resp.put("success", false);
            resp.put("error", "Valid destination coordinates are required.");
            return ResponseEntity.badRequest().body(resp);
        }

        Bus bus = busDao.findById(busId);
        if (bus == null) {
            resp.put("success", false);
            resp.put("error", "Selected bus not found.");
            return ResponseEntity.status(404).body(resp);
        }

        resp.put("bus_id", bus.getId());
        resp.put("bus_number", bus.getBusNumber());
        resp.put("bus_name", bus.getBusName());
        resp.put("active_trip_id", bus.getActiveTripId());
        resp.put("trip_id", bus.getActiveTripId());
        resp.put("route_id", bus.getActiveRouteId());
        resp.put("destination", Map.of(
                "name", (destName != null && !destName.isBlank()) ? destName.trim() : "Selected Destination",
                "latitude", destLat,
                "longitude", destLon
        ));

        // Fetch ONLY actual live driver GPS for the active trip (never fallback to static stops)
        if (bus.getActiveTripId() == null) {
            resp.put("success", true);
            resp.put("location_available", false);
            resp.put("route_available", false);
            resp.put("eta_text", "Waiting for active trip");
            resp.put("message", "No active trip on this bus yet. Waiting for driver to start trip and stream GPS.");
            return ResponseEntity.ok(resp);
        }

        BusLocation loc = locationDao.findLatestLocationByTripId(bus.getActiveTripId(), busId);
        if (loc == null || loc.getLatitude() == null || loc.getLongitude() == null) {
            resp.put("success", true);
            resp.put("location_available", false);
            resp.put("route_available", false);
            resp.put("eta_text", "Waiting for driver GPS");
            resp.put("message", "Active trip started, waiting for live GPS coordinates from driver device.");
            return ResponseEntity.ok(resp);
        }

        Trip activeTrip = tripDao.findById(bus.getActiveTripId());
        double busLat = loc.getLatitude().doubleValue();
        double busLon = loc.getLongitude().doubleValue();

        Map<String, Object> busLocMap = new HashMap<>();
        busLocMap.put("latitude", busLat);
        busLocMap.put("longitude", busLon);
        busLocMap.put("accuracy", loc.getAccuracy());
        busLocMap.put("speed", loc.getSpeed() != null ? loc.getSpeed() : BigDecimal.ZERO);
        busLocMap.put("timestamp", loc.getTimestamp() != null ? loc.getTimestamp().toString() : null);
        busLocMap.put("updated_at_ms", loc.getTimestamp() != null ? Timestamp.valueOf(loc.getTimestamp()).getTime() : null);
        busLocMap.put("time_ago", loc.getTimeAgo() != null ? loc.getTimeAgo() : "just now");
        busLocMap.put("route_deviation_status", activeTrip != null ? activeTrip.getRouteDeviationStatus() : "ON_ROUTE");
        busLocMap.put("route_version", activeTrip != null ? activeTrip.getRouteVersion() : 1);
        busLocMap.put("reroute_reason", activeTrip != null ? activeTrip.getRerouteReason() : null);

        resp.put("success", true);
        resp.put("location_available", true);
        resp.put("bus_location", busLocMap);

        // Compute dynamic road path from actual live bus GPS -> selected destination
        RoutingService.RoadPathResult roadResult = googleMapsService.computeDynamicRoute(busLat, busLon, destLat, destLon);
        if (!roadResult.success || roadResult.coordinatesLatLon == null || roadResult.coordinatesLatLon.size() < 2) {
            resp.put("route_available", false);
            resp.put("distance_km", null);
            resp.put("minutes", null);
            resp.put("eta_text", "ETA unavailable");
            resp.put("remaining_travel_time", "ETA unavailable");
            resp.put("distance_source", roadResult.source);
            resp.put("route_geometry", List.of());
        } else {
            Double liveSpeed = loc.getSpeed() != null ? loc.getSpeed().doubleValue() : null;
            int mins = (int) Math.max(1, Math.round(roadResult.totalDurationMinutes));
            if (liveSpeed != null && liveSpeed > 8.0) {
                double liveMins = (roadResult.totalDistanceKm / liveSpeed) * 60.0;
                mins = (int) Math.max(1, Math.round(roadResult.totalDurationMinutes * 0.65 + liveMins * 0.35));
            }
            String etaLabel = mins < 60
                    ? mins + " min" + (mins == 1 ? "" : "s")
                    : (mins / 60) + " hr " + (mins % 60) + " min" + ((mins % 60) == 1 ? "" : "s");

            resp.put("route_available", true);
            resp.put("distance_km", roadResult.totalDistanceKm);
            resp.put("minutes", mins);
            resp.put("eta_text", etaLabel);
            resp.put("remaining_travel_time", etaLabel);
            resp.put("distance_source", roadResult.source);
            resp.put("route_geometry", roadResult.coordinatesLatLon);
        }

        if (studentLat != null && studentLon != null && Double.isFinite(studentLat) && Double.isFinite(studentLon)) {
            double studToBusKm = haversineService.calculateDistance(studentLat, studentLon, busLat, busLon);
            double studToDestKm = haversineService.calculateDistance(studentLat, studentLon, destLat, destLon);
            resp.put("student_to_bus_km", BigDecimal.valueOf(studToBusKm).setScale(2, java.math.RoundingMode.HALF_UP).doubleValue());
            resp.put("student_to_destination_km", BigDecimal.valueOf(studToDestKm).setScale(2, java.math.RoundingMode.HALF_UP).doubleValue());
        }

        return ResponseEntity.ok(resp);
    }
}
