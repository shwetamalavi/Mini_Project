package edu.pesit.bustracker.controller;

import edu.pesit.bustracker.dao.BusDao;
import edu.pesit.bustracker.dao.LocationDao;
import edu.pesit.bustracker.dao.RouteDao;
import edu.pesit.bustracker.dao.TripDao;
import edu.pesit.bustracker.model.*;
import edu.pesit.bustracker.service.HaversineService;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.math.BigDecimal;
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

    public ApiController(BusDao busDao, RouteDao routeDao, LocationDao locationDao, TripDao tripDao, HaversineService haversineService) {
        this.busDao = busDao;
        this.routeDao = routeDao;
        this.locationDao = locationDao;
        this.tripDao = tripDao;
        this.haversineService = haversineService;
    }

    @GetMapping("/admin/active-fleet-locations")
    public ResponseEntity<Map<String, Object>> getActiveFleetLocations() {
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
                item.put("speed", loc.getSpeed());
                item.put("heading", loc.getHeading());
                item.put("time_ago", loc.getTimeAgo());
                item.put("is_stale", loc.getIsStale());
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
    public ResponseEntity<Map<String, Object>> getBusLocation(@PathVariable("id") int id) {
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
            Map<String, Object> busInfo = new HashMap<>();
            busInfo.put("id", bus.getId());
            busInfo.put("bus_number", bus.getBusNumber());
            busInfo.put("bus_name", bus.getBusName());
            busInfo.put("is_active_trip", false);
            busInfo.put("driver_name", "Not Assigned");
            busInfo.put("driver_phone", "");
            resp.put("bus", busInfo);
            return ResponseEntity.ok(resp);
        }

        BusLocation loc = locationDao.findLatestLocationByBusId(id);
        if (loc == null) {
            resp.put("success", true);
            resp.put("location_available", false);
            resp.put("message", "Location unavailable. Driver has not started broadcasting GPS yet.");
            Map<String, Object> busInfo = new HashMap<>();
            busInfo.put("id", bus.getId());
            busInfo.put("bus_number", bus.getBusNumber());
            busInfo.put("bus_name", bus.getBusName());
            busInfo.put("is_active_trip", true);
            busInfo.put("driver_name", bus.getActiveDriverName() != null ? bus.getActiveDriverName() : "Not Assigned");
            busInfo.put("driver_phone", bus.getActiveDriverPhone() != null ? bus.getActiveDriverPhone() : "");
            resp.put("bus", busInfo);
            return ResponseEntity.ok(resp);
        }

        resp.put("success", true);
        resp.put("location_available", true);

        Map<String, Object> locationMap = new HashMap<>();
        locationMap.put("latitude", loc.getLatitude());
        locationMap.put("longitude", loc.getLongitude());
        locationMap.put("speed", loc.getSpeed() != null ? loc.getSpeed() : BigDecimal.ZERO);
        locationMap.put("heading", loc.getHeading() != null ? loc.getHeading() : BigDecimal.ZERO);
        locationMap.put("timestamp", loc.getTimestamp() != null ? loc.getTimestamp().toString() : null);
        locationMap.put("time_ago", loc.getTimeAgo() != null ? loc.getTimeAgo() : "just now");
        locationMap.put("is_stale", Boolean.TRUE.equals(loc.getIsStale()));
        resp.put("location", locationMap);
        resp.put("bus_location", locationMap);

        Map<String, Object> tripMap = new HashMap<>();
        tripMap.put("id", loc.getTripId());
        tripMap.put("route_id", loc.getRouteId());
        tripMap.put("route_name", loc.getRouteName() != null ? loc.getRouteName() : "PESITM Route");
        tripMap.put("driver_name", loc.getDriverName() != null ? loc.getDriverName() : "Assigned Driver");
        tripMap.put("driver_phone", loc.getDriverPhone() != null ? loc.getDriverPhone() : "");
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

    @PostMapping("/admin/routes")
    public ResponseEntity<Map<String, Object>> createRouteApi(@RequestBody Map<String, Object> payload) {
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
    public ResponseEntity<Map<String, Object>> updateRouteApi(@PathVariable("id") int id, @RequestBody Map<String, Object> payload) {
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
    public ResponseEntity<Map<String, Object>> deleteRouteApi(@PathVariable("id") int id) {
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
    public ResponseEntity<Map<String, Object>> toggleRouteStatusApi(@PathVariable("id") int id) {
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
    public ResponseEntity<Map<String, Object>> getEta(@RequestParam("bus_id") int busId,
                                                      @RequestParam("stop_id") int stopId) {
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

        BusLocation loc = locationDao.findLatestLocationByBusId(busId);
        if (loc == null) {
            resp.put("success", true);
            resp.put("location_available", false);
            resp.put("message", "Cannot calculate ETA because bus location is currently unavailable.");
            return ResponseEntity.ok(resp);
        }

        double distanceKm = haversineService.calculateDistance(
                loc.getLatitude().doubleValue(), loc.getLongitude().doubleValue(),
                stop.getLatitude().doubleValue(), stop.getLongitude().doubleValue()
        );

        Map<String, Object> etaResult = haversineService.calculateEta(distanceKm, loc.getSpeed() != null ? loc.getSpeed().doubleValue() : null);

        resp.put("success", true);
        resp.put("location_available", true);
        resp.put("distance_km", distanceKm);
        resp.put("minutes", etaResult.get("minutes"));
        resp.put("eta_text", etaResult.get("eta_text"));
        resp.put("is_arrived", etaResult.get("is_arrived"));
        resp.put("label", "Approximate ETA");
        resp.put("time_ago", loc.getTimeAgo());
        resp.put("is_stale", loc.getIsStale());

        Map<String, Object> busLoc = new HashMap<>();
        busLoc.put("latitude", loc.getLatitude());
        busLoc.put("longitude", loc.getLongitude());
        busLoc.put("speed", loc.getSpeed() != null ? loc.getSpeed() : BigDecimal.ZERO);
        busLoc.put("time_ago", loc.getTimeAgo() != null ? loc.getTimeAgo() : "just now");
        resp.put("bus_location", busLoc);
        resp.put("location", busLoc);

        Map<String, Object> stopInfo = new HashMap<>();
        stopInfo.put("id", stop.getId());
        stopInfo.put("name", stop.getStopName());
        stopInfo.put("stop_name", stop.getStopName());
        stopInfo.put("stop_order", stop.getStopOrder());
        stopInfo.put("latitude", stop.getLatitude());
        stopInfo.put("longitude", stop.getLongitude());
        resp.put("stop", stopInfo);

        return ResponseEntity.ok(resp);
    }
}
