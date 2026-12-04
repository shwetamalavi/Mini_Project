package edu.pesit.bustracker.controller;

import edu.pesit.bustracker.dao.BusDao;
import edu.pesit.bustracker.dao.LocationDao;
import edu.pesit.bustracker.dao.RouteDao;
import edu.pesit.bustracker.dao.TripDao;
import edu.pesit.bustracker.model.*;
import edu.pesit.bustracker.service.AdminAuthService;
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
            AdminAuthService adminAuthService) {
        this.busDao = busDao;
        this.routeDao = routeDao;
        this.locationDao = locationDao;
        this.tripDao = tripDao;
        this.haversineService = haversineService;
        this.liveLocationStreamService = liveLocationStreamService;
        this.routingService = routingService;
        this.reverseGeocodingService = reverseGeocodingService;
        this.adminAuthService = adminAuthService;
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

        Integer effectiveRouteId = (requestedRouteId != null) ? requestedRouteId : bus.getActiveRouteId();
        boolean routeMatched = (requestedRouteId == null) || requestedRouteId.equals(bus.getActiveRouteId());
        List<BusStop> scheduledStops = effectiveRouteId != null ? routeDao.findStopsByRouteId(effectiveRouteId) : List.of();
        Double accMeters = loc.getAccuracy() != null ? loc.getAccuracy().doubleValue() : null;
        RoutingService.RouteAnalysis routeAnalysis = routingService.analyzeRouteProgress(
                loc.getLatitude().doubleValue(), loc.getLongitude().doubleValue(), accMeters, scheduledStops);
        boolean outsideScheduledRoute = routeAnalysis.outsideRoute || !routeMatched;

        Map<String, Object> locationMap = new HashMap<>();
        locationMap.put("latitude", loc.getLatitude());
        locationMap.put("longitude", loc.getLongitude());
        locationMap.put("accuracy", loc.getAccuracy());
        locationMap.put("speed", loc.getSpeed() != null ? loc.getSpeed() : BigDecimal.ZERO);
        locationMap.put("heading", loc.getHeading() != null ? loc.getHeading() : BigDecimal.ZERO);
        locationMap.put("timestamp", loc.getTimestamp() != null ? loc.getTimestamp().toString() : null);
        locationMap.put("updated_at_ms", loc.getTimestamp() != null ? Timestamp.valueOf(loc.getTimestamp()).getTime() : null);
        locationMap.put("time_ago", loc.getTimeAgo() != null ? loc.getTimeAgo() : "just now");
        locationMap.put("is_stale", Boolean.TRUE.equals(loc.getIsStale()));
        locationMap.put("off_route", outsideScheduledRoute);
        locationMap.put("outside_scheduled_route", outsideScheduledRoute);
        locationMap.put("off_route_km", routeAnalysis.offRouteKm);
        locationMap.put("route_status", outsideScheduledRoute ? "OUTSIDE_SCHEDULED_ROUTE" : "ON_SCHEDULED_ROUTE");
        locationMap.put("route_matched", routeMatched);
        locationMap.put("scheduled_route_id", effectiveRouteId);
        if (!outsideScheduledRoute && routeAnalysis.nextStop != null) {
            locationMap.put("progress_percent", routeAnalysis.progressPercent);
            locationMap.put("next_stop_id", routeAnalysis.nextStop.getId());
            locationMap.put("next_stop_name", routeAnalysis.nextStop.getStopName());
            locationMap.put("next_stop_order", routeAnalysis.nextStop.getStopOrder());
            locationMap.put("next_stop_distance_km", routeAnalysis.nextStopDistanceKm);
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
        tripMap.put("driver_name", loc.getDriverName() != null ? loc.getDriverName() : (bus.getActiveDriverName() != null ? bus.getActiveDriverName() : "Assigned Driver"));
        tripMap.put("driver_phone", loc.getDriverPhone() != null ? loc.getDriverPhone() : (bus.getActiveDriverPhone() != null ? bus.getActiveDriverPhone() : ""));
        tripMap.put("bus_number", bus.getBusNumber());
        tripMap.put("bus_name", bus.getBusName());
        resp.put("trip", tripMap);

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

        Integer effectiveRouteId = (requestedRouteId != null) ? requestedRouteId : bus.getActiveRouteId();
        boolean routeMatched = (requestedRouteId == null) || requestedRouteId.equals(bus.getActiveRouteId());
        boolean stopBelongsToRoute = (effectiveRouteId == null) || effectiveRouteId.equals(stop.getRouteId());
        List<BusStop> routeStops = effectiveRouteId != null ? routeDao.findStopsByRouteId(effectiveRouteId) : List.of();
        Double accParam = loc.getAccuracy() != null ? loc.getAccuracy().doubleValue() : 30.0;
        RoutingService.RouteAnalysis analysis = routingService.analyzeRouteProgress(busLat, busLon, accParam, routeStops);
        boolean outsideScheduledRoute = analysis.outsideRoute || !routeMatched || !stopBelongsToRoute;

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
        resp.put("route_matched", routeMatched);
        resp.put("stop_matched", stopBelongsToRoute);
        resp.put("off_route", outsideScheduledRoute);
        resp.put("outside_scheduled_route", outsideScheduledRoute);
        resp.put("off_route_km", analysis.offRouteKm);
        resp.put("route_status", outsideScheduledRoute ? "OUTSIDE_SCHEDULED_ROUTE" : "ON_SCHEDULED_ROUTE");
        resp.put("bus_location", busLoc);
        resp.put("location", busLoc);
        resp.put("stop", stopInfo);

        // If outside the scheduled route or unrelated stop/route, never emit route progress or ETA
        if (outsideScheduledRoute) {
            resp.put("distance_km", null);
            resp.put("straight_distance_km", null);
            resp.put("distance_source", "outside_scheduled_route");
            resp.put("minutes", null);
            resp.put("eta_text", "Outside Scheduled Route");
            resp.put("is_arrived", false);
            resp.put("is_passed", false);
            resp.put("label", "Outside Scheduled Route");
            resp.put("message", !stopBelongsToRoute
                    ? "Selected stop does not belong to the active scheduled route."
                    : "Bus is " + analysis.offRouteKm + " km outside the scheduled route.");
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
        boolean alreadyPassed = (targetIdx >= 0 && analysis.nextStopIdx > targetIdx && !arrived);

        if (alreadyPassed) {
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
}
