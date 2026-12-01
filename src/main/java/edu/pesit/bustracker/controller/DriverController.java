package edu.pesit.bustracker.controller;

import edu.pesit.bustracker.dao.BusDao;
import edu.pesit.bustracker.dao.DriverDao;
import edu.pesit.bustracker.dao.LocationDao;
import edu.pesit.bustracker.dao.RouteDao;
import edu.pesit.bustracker.dao.TripDao;
import edu.pesit.bustracker.model.Bus;
import edu.pesit.bustracker.model.BusStop;
import edu.pesit.bustracker.model.Driver;
import edu.pesit.bustracker.model.Route;
import edu.pesit.bustracker.model.Trip;
import jakarta.servlet.http.HttpSession;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

import java.math.BigDecimal;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

@Controller
@RequestMapping("/driver")
public class DriverController {

    private final DriverDao driverDao;
    private final BusDao busDao;
    private final RouteDao routeDao;
    private final TripDao tripDao;
    private final LocationDao locationDao;

    public DriverController(DriverDao driverDao, BusDao busDao, RouteDao routeDao, TripDao tripDao,
            LocationDao locationDao) {
        this.driverDao = driverDao;
        this.busDao = busDao;
        this.routeDao = routeDao;
        this.tripDao = tripDao;
        this.locationDao = locationDao;
    }

    @GetMapping("/dashboard")
    public String dashboard(HttpSession session, Model model, RedirectAttributes redirectAttributes) {
        String role = (String) session.getAttribute("role");
        Integer userId = (Integer) session.getAttribute("user_id");

        if (role == null || !"driver".equalsIgnoreCase(role)) {
            redirectAttributes.addFlashAttribute("error", "Access denied: Driver credentials required.");
            return "redirect:/login";
        }

        Driver driver = driverDao.findByUserId(userId);
        if (driver == null) {
            redirectAttributes.addFlashAttribute("error", "Driver profile not found.");
            return "redirect:/logout";
        }

        Trip activeTrip = tripDao.findActiveTripByDriver(driver.getId());
        List<Bus> availableBuses = busDao.findAllBuses("active");
        List<Route> routes = routeDao.findAllRoutes();
        List<Trip> recentTrips = tripDao.findTripHistoryByDriver(driver.getId(), 5);

        List<BusStop> assignedRouteStops = (driver.getAssignedRouteId() != null)
                ? routeDao.findStopsByRouteId(driver.getAssignedRouteId())
                : List.of();

        List<BusStop> activeTripStops = (activeTrip != null && activeTrip.getRouteId() != null)
                ? routeDao.findStopsByRouteId(activeTrip.getRouteId())
                : assignedRouteStops;

        model.addAttribute("driver", driver);
        model.addAttribute("active_trip", activeTrip);
        model.addAttribute("assigned_route_stops", assignedRouteStops);
        model.addAttribute("active_trip_stops", activeTripStops);
        model.addAttribute("buses", availableBuses);
        model.addAttribute("routes", routes);
        model.addAttribute("recent_trips", recentTrips);
        model.addAttribute("app_title", "TRANSITX-Real-Time bus Tracking and ETA System");
        model.addAttribute("college_name", "PES Institute of Technology (PESIT)");

        return "driver_dashboard";
    }

    @PostMapping("/start-trip")
    @ResponseBody
    public ResponseEntity<Map<String, Object>> startTrip(@RequestBody Map<String, Object> payload,
            HttpSession session) {
        Map<String, Object> resp = new HashMap<>();
        String role = (String) session.getAttribute("role");
        Integer driverId = (Integer) session.getAttribute("driver_id");

        if (role == null || !"driver".equalsIgnoreCase(role) || driverId == null) {
            resp.put("success", false);
            resp.put("error", "Unauthorized. Driver login required.");
            return ResponseEntity.status(401).body(resp);
        }

        Integer busId = payload.get("bus_id") != null ? Integer.valueOf(payload.get("bus_id").toString()) : null;
        Integer routeId = payload.get("route_id") != null ? Integer.valueOf(payload.get("route_id").toString()) : null;
        String notes = payload.get("notes") != null ? payload.get("notes").toString() : "";

        if (busId == null || routeId == null) {
            resp.put("success", false);
            resp.put("error", "Please select both a bus and a route.");
            return ResponseEntity.badRequest().body(resp);
        }

        try {
            Trip trip = tripDao.startTrip(driverId, busId, routeId, notes);
            resp.put("success", true);
            resp.put("message", "Trip started successfully.");
            resp.put("trip", trip);
            return ResponseEntity.ok(resp);
        } catch (Exception e) {
            resp.put("success", false);
            resp.put("error", e.getMessage());
            return ResponseEntity.badRequest().body(resp);
        }
    }

    @PostMapping("/stop-trip")
    @ResponseBody
    public ResponseEntity<Map<String, Object>> stopTrip(@RequestBody Map<String, Object> payload, HttpSession session) {
        Map<String, Object> resp = new HashMap<>();
        String role = (String) session.getAttribute("role");

        if (role == null || !"driver".equalsIgnoreCase(role)) {
            resp.put("success", false);
            resp.put("error", "Unauthorized.");
            return ResponseEntity.status(401).body(resp);
        }

        Integer tripId = payload.get("trip_id") != null ? Integer.valueOf(payload.get("trip_id").toString()) : null;
        if (tripId == null) {
            resp.put("success", false);
            resp.put("error", "Trip ID is required.");
            return ResponseEntity.badRequest().body(resp);
        }

        try {
            tripDao.endTrip(tripId);
            resp.put("success", true);
            resp.put("message", "Trip ended successfully. Bus is now idle.");
            return ResponseEntity.ok(resp);
        } catch (Exception e) {
            resp.put("success", false);
            resp.put("error", e.getMessage());
            return ResponseEntity.badRequest().body(resp);
        }
    }

    @PostMapping("/update-location")
    @ResponseBody
    public ResponseEntity<Map<String, Object>> updateLocation(@RequestBody Map<String, Object> payload,
            HttpSession session) {
        Map<String, Object> resp = new HashMap<>();
        String role = (String) session.getAttribute("role");

        if (role == null || !"driver".equalsIgnoreCase(role)) {
            resp.put("success", false);
            resp.put("error", "Unauthorized.");
            return ResponseEntity.status(401).body(resp);
        }

        try {
            Object rawTripId = payload.get("trip_id") != null ? payload.get("trip_id") : payload.get("tripId");
            Object rawBusId = payload.get("bus_id") != null ? payload.get("bus_id") : payload.get("busId");

            if (rawTripId == null || rawBusId == null) {
                resp.put("success", false);
                resp.put("error", "Missing trip_id or bus_id in telemetry payload.");
                return ResponseEntity.badRequest().body(resp);
            }

            int tripId = Integer.parseInt(rawTripId.toString());
            int busId = Integer.parseInt(rawBusId.toString());
            BigDecimal lat = new BigDecimal(payload.get("latitude").toString());
            BigDecimal lon = new BigDecimal(payload.get("longitude").toString());
            BigDecimal speed = payload.get("speed") != null ? new BigDecimal(payload.get("speed").toString())
                    : BigDecimal.ZERO;
            BigDecimal heading = payload.get("heading") != null ? new BigDecimal(payload.get("heading").toString())
                    : BigDecimal.ZERO;

            // Validate coordinate range
            if (lat.doubleValue() < -90.0 || lat.doubleValue() > 90.0 || lon.doubleValue() < -180.0
                    || lon.doubleValue() > 180.0) {
                resp.put("success", false);
                resp.put("error", "Coordinates out of bounds.");
                return ResponseEntity.badRequest().body(resp);
            }

            locationDao.recordLocation(tripId, busId, lat, lon, speed, heading);
            resp.put("success", true);
            resp.put("message", "Location broadcast recorded.");
            return ResponseEntity.ok(resp);
        } catch (Exception e) {
            resp.put("success", false);
            resp.put("error", "Invalid telemetry data: " + e.getMessage());
            return ResponseEntity.badRequest().body(resp);
        }
    }
}
