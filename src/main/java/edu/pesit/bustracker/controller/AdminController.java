package edu.pesit.bustracker.controller;

import edu.pesit.bustracker.dao.*;
import edu.pesit.bustracker.model.*;
import edu.pesit.bustracker.service.PasswordService;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpSession;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

import java.io.IOException;
import java.io.PrintWriter;
import java.math.BigDecimal;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

@Controller
@RequestMapping("/admin")
public class AdminController {

    private final BusDao busDao;
    private final DriverDao driverDao;
    private final RouteDao routeDao;
    private final TripDao tripDao;
    private final UserDao userDao;
    private final PasswordService passwordService;

    public AdminController(BusDao busDao, DriverDao driverDao, RouteDao routeDao,
                           TripDao tripDao, UserDao userDao, PasswordService passwordService) {
        this.busDao = busDao;
        this.driverDao = driverDao;
        this.routeDao = routeDao;
        this.tripDao = tripDao;
        this.userDao = userDao;
        this.passwordService = passwordService;
    }

    private boolean isAdmin(HttpSession session) {
        String role = (String) session.getAttribute("role");
        return "admin".equalsIgnoreCase(role);
    }

    @GetMapping("/dashboard")
    public String dashboard(HttpSession session, Model model, RedirectAttributes redirectAttributes) {
        if (!isAdmin(session)) {
            redirectAttributes.addFlashAttribute("error", "Access denied: Administrator privileges required.");
            return "redirect:/login";
        }

        // Gather fleet KPI statistics
        Map<String, Object> stats = new HashMap<>();
        stats.put("total_buses", busDao.countTotalBuses());
        stats.put("active_buses", busDao.countActiveBuses());
        stats.put("inactive_buses", busDao.countInactiveBuses());
        stats.put("total_drivers", driverDao.countTotalDrivers());
        stats.put("available_drivers", driverDao.countAvailableDrivers());
        stats.put("total_routes", routeDao.countRoutes());
        stats.put("active_trips", tripDao.countActiveTrips());
        stats.put("completed_trips", tripDao.countCompletedTrips());
        stats.put("total_trips", tripDao.countTotalTrips());
        stats.put("total_students", userDao.countStudents());

        List<Bus> buses = busDao.findAllBuses(null);
        List<Driver> drivers = driverDao.findAllDrivers();
        List<Route> routes = routeDao.findAllRoutes();
        List<Trip> activeTrips = tripDao.findAllActiveTrips();
        List<Trip> tripHistory = tripDao.findTripHistory(50);
        List<Trip> allTrips = tripDao.findAllTripsForReport();
        List<Student> students = userDao.findAllStudents();

        model.addAttribute("stats", stats);
        model.addAttribute("buses", buses);
        model.addAttribute("drivers", drivers);
        model.addAttribute("routes", routes);
        model.addAttribute("active_trips", activeTrips);
        model.addAttribute("trip_history", tripHistory);
        model.addAttribute("all_trips", allTrips);
        model.addAttribute("students", students);
        model.addAttribute("app_title", "TRANSITX-Real-Time bus Tracking and ETA System");
        model.addAttribute("college_name", "PES Institute of Technology (PESIT)");

        return "admin_dashboard";
    }

    // Bus Fleet Management
    @PostMapping("/bus/add")
    public String addBus(@RequestParam("bus_number") String busNumber,
                         @RequestParam("bus_name") String busName,
                         @RequestParam(value = "capacity", defaultValue = "50") int capacity,
                         @RequestParam(value = "status", defaultValue = "active") String status,
                         HttpSession session, RedirectAttributes redirectAttributes) {
        if (!isAdmin(session)) return "redirect:/login";
        try {
            busDao.createBus(busNumber.trim(), busName.trim(), capacity, status);
            redirectAttributes.addFlashAttribute("success", "Bus added successfully.");
        } catch (Exception e) {
            redirectAttributes.addFlashAttribute("error", "Failed to add bus: " + e.getMessage());
        }
        return "redirect:/admin/dashboard?tab=buses";
    }

    @PostMapping("/bus/edit/{id}")
    public String editBus(@PathVariable("id") int id,
                          @RequestParam("bus_number") String busNumber,
                          @RequestParam("bus_name") String busName,
                          @RequestParam(value = "capacity", defaultValue = "50") int capacity,
                          @RequestParam(value = "status", defaultValue = "active") String status,
                          HttpSession session, RedirectAttributes redirectAttributes) {
        if (!isAdmin(session)) return "redirect:/login";
        try {
            busDao.updateBus(id, busNumber.trim(), busName.trim(), capacity, status);
            redirectAttributes.addFlashAttribute("success", "Bus updated successfully.");
        } catch (Exception e) {
            redirectAttributes.addFlashAttribute("error", "Update failed: " + e.getMessage());
        }
        return "redirect:/admin/dashboard?tab=buses";
    }

    @PostMapping("/bus/delete/{id}")
    public String deleteBus(@PathVariable("id") int id, HttpSession session, RedirectAttributes redirectAttributes) {
        if (!isAdmin(session)) return "redirect:/login";
        try {
            busDao.deleteBus(id);
            redirectAttributes.addFlashAttribute("success", "Bus removed from fleet.");
        } catch (Exception e) {
            redirectAttributes.addFlashAttribute("error", "Delete failed: " + e.getMessage());
        }
        return "redirect:/admin/dashboard?tab=buses";
    }

    // Driver Management
    @PostMapping("/driver/add")
    public String addDriver(@RequestParam("username") String username,
                            @RequestParam("full_name") String fullName,
                            @RequestParam("email") String email,
                            @RequestParam("password") String password,
                            @RequestParam("license_number") String licenseNumber,
                            @RequestParam("phone") String phone,
                            @RequestParam(value = "experience_years", defaultValue = "0") int exp,
                            HttpSession session, RedirectAttributes redirectAttributes) {
        if (!isAdmin(session)) return "redirect:/login";
        try {
            String hash = passwordService.hashPassword(password);
            driverDao.createDriver(username.trim(), email.trim(), hash, fullName.trim(), licenseNumber.trim(), phone.trim(), exp, "available");
            redirectAttributes.addFlashAttribute("success", "Driver registered successfully.");
        } catch (Exception e) {
            redirectAttributes.addFlashAttribute("error", "Driver creation failed: " + e.getMessage());
        }
        return "redirect:/admin/dashboard?tab=drivers";
    }

    @PostMapping("/driver/delete/{id}")
    public String deleteDriver(@PathVariable("id") int id, HttpSession session, RedirectAttributes redirectAttributes) {
        if (!isAdmin(session)) return "redirect:/login";
        try {
            driverDao.deleteDriver(id);
            redirectAttributes.addFlashAttribute("success", "Driver removed successfully.");
        } catch (Exception e) {
            redirectAttributes.addFlashAttribute("error", "Delete failed: " + e.getMessage());
        }
        return "redirect:/admin/dashboard?tab=drivers";
    }

    @PostMapping("/driver/edit/{id}")
    public String editDriver(@PathVariable("id") int id,
                             @RequestParam("full_name") String fullName,
                             @RequestParam("email") String email,
                             @RequestParam("license_number") String licenseNumber,
                             @RequestParam("phone") String phone,
                             @RequestParam(value = "experience_years", defaultValue = "0") int exp,
                             @RequestParam(value = "status", defaultValue = "available") String status,
                             HttpSession session, RedirectAttributes redirectAttributes) {
        if (!isAdmin(session)) return "redirect:/login";
        try {
            driverDao.updateDriver(id, fullName.trim(), email.trim(), licenseNumber.trim(), phone.trim(), exp, status.trim());
            redirectAttributes.addFlashAttribute("success", "Driver profile updated successfully.");
        } catch (Exception e) {
            redirectAttributes.addFlashAttribute("error", "Driver update failed: " + e.getMessage());
        }
        return "redirect:/admin/dashboard?tab=drivers";
    }

    @PostMapping("/driver/toggle-status/{id}")
    public String toggleDriverStatus(@PathVariable("id") int id, HttpSession session, RedirectAttributes redirectAttributes) {
        if (!isAdmin(session)) return "redirect:/login";
        try {
            driverDao.toggleDriverStatus(id);
            redirectAttributes.addFlashAttribute("success", "Driver status toggled successfully.");
        } catch (Exception e) {
            redirectAttributes.addFlashAttribute("error", "Failed to update driver status: " + e.getMessage());
        }
        return "redirect:/admin/dashboard?tab=drivers";
    }

    // Student Management
    @PostMapping("/student/edit/{id}")
    public String editStudent(@PathVariable("id") int id,
                              @RequestParam("full_name") String fullName,
                              @RequestParam("email") String email,
                              @RequestParam("roll_number") String rollNumber,
                              @RequestParam("department") String department,
                              @RequestParam("phone") String phone,
                              HttpSession session, RedirectAttributes redirectAttributes) {
        if (!isAdmin(session)) return "redirect:/login";
        try {
            userDao.updateStudent(id, fullName.trim(), email.trim(), rollNumber.trim(), department.trim(), phone.trim());
            redirectAttributes.addFlashAttribute("success", "Student record updated successfully.");
        } catch (Exception e) {
            redirectAttributes.addFlashAttribute("error", "Student update failed: " + e.getMessage());
        }
        return "redirect:/admin/dashboard?tab=students";
    }

    @PostMapping("/student/toggle-status/{id}")
    public String toggleStudentStatus(@PathVariable("id") int id, HttpSession session, RedirectAttributes redirectAttributes) {
        if (!isAdmin(session)) return "redirect:/login";
        try {
            userDao.toggleStudentStatus(id);
            redirectAttributes.addFlashAttribute("success", "Student account status updated.");
        } catch (Exception e) {
            redirectAttributes.addFlashAttribute("error", "Failed to toggle student account: " + e.getMessage());
        }
        return "redirect:/admin/dashboard?tab=students";
    }

    @PostMapping("/student/delete/{id}")
    public String deleteStudent(@PathVariable("id") int id, HttpSession session, RedirectAttributes redirectAttributes) {
        if (!isAdmin(session)) return "redirect:/login";
        try {
            userDao.deleteStudent(id);
            redirectAttributes.addFlashAttribute("success", "Student account deleted.");
        } catch (Exception e) {
            redirectAttributes.addFlashAttribute("error", "Failed to delete student: " + e.getMessage());
        }
        return "redirect:/admin/dashboard?tab=students";
    }

    // Routes & Stops Management
    @PostMapping("/route/add")
    public String addRoute(@RequestParam("route_name") String routeName,
                           @RequestParam(value = "starting_point", required = false) String startingPoint,
                           @RequestParam(value = "source", required = false) String source,
                           @RequestParam("destination") String destination,
                           @RequestParam(value = "departure_time", defaultValue = "08:00 AM") String departureTime,
                           @RequestParam(value = "estimated_arrival_time", defaultValue = "09:00 AM") String estimatedArrivalTime,
                           @RequestParam(value = "status", defaultValue = "active") String status,
                           @RequestParam(value = "assigned_bus_id", required = false) Integer assignedBusId,
                           @RequestParam(value = "assigned_driver_id", required = false) Integer assignedDriverId,
                           @RequestParam(value = "total_distance_km", defaultValue = "0.0") BigDecimal distanceKm,
                           @RequestParam(value = "description", required = false) String description,
                           @RequestParam(value = "stop_names", required = false) List<String> stopNames,
                           @RequestParam(value = "stop_lats", required = false) List<BigDecimal> stopLats,
                           @RequestParam(value = "stop_lons", required = false) List<BigDecimal> stopLons,
                           HttpSession session, RedirectAttributes redirectAttributes) {
        if (!isAdmin(session)) return "redirect:/login";
        try {
            if (routeName == null || routeName.isBlank()) {
                redirectAttributes.addFlashAttribute("error", "Route Name is required.");
                return "redirect:/admin/dashboard?tab=routes";
            }
            String start = (startingPoint != null && !startingPoint.isBlank()) ? startingPoint.trim() : (source != null ? source.trim() : "");
            if (start.isBlank()) {
                redirectAttributes.addFlashAttribute("error", "Starting Point is required.");
                return "redirect:/admin/dashboard?tab=routes";
            }
            if (destination == null || destination.isBlank()) {
                redirectAttributes.addFlashAttribute("error", "Destination is required.");
                return "redirect:/admin/dashboard?tab=routes";
            }

            if (departureTime == null || departureTime.isBlank()) departureTime = "08:00 AM";
            if (estimatedArrivalTime == null || estimatedArrivalTime.isBlank()) estimatedArrivalTime = "09:00 AM";
            if (status == null || status.isBlank()) status = "active";
            if (distanceKm == null) distanceKm = BigDecimal.ZERO;

            int newRouteId = routeDao.createRoute(routeName.trim(), start, destination.trim(), departureTime.trim(), estimatedArrivalTime.trim(), status, assignedBusId, assignedDriverId, description, distanceKm, "college");
            
            // Add initial sequenced stops if provided in the dynamic stops table
            if (stopNames != null && !stopNames.isEmpty()) {
                int order = 1;
                for (int i = 0; i < stopNames.size(); i++) {
                    String sName = stopNames.get(i);
                    if (sName != null && !sName.isBlank()) {
                        BigDecimal lat = (stopLats != null && i < stopLats.size() && stopLats.get(i) != null) ? stopLats.get(i) : BigDecimal.ZERO;
                        BigDecimal lon = (stopLons != null && i < stopLons.size() && stopLons.get(i) != null) ? stopLons.get(i) : BigDecimal.ZERO;
                        routeDao.createStop(newRouteId, sName.trim(), lat, lon, order++);
                    }
                }
            }

            redirectAttributes.addFlashAttribute("success", "Route '" + routeName + "' created with sequenced stops and assigned successfully.");
        } catch (Exception e) {
            redirectAttributes.addFlashAttribute("error", "Route creation failed: " + e.getMessage());
        }
        return "redirect:/admin/dashboard?tab=routes";
    }

    @PostMapping("/route/toggle-status/{id}")
    public String toggleRouteStatus(@PathVariable("id") int id, HttpSession session, RedirectAttributes redirectAttributes) {
        if (!isAdmin(session)) return "redirect:/login";
        try {
            routeDao.toggleRouteStatus(id);
            redirectAttributes.addFlashAttribute("success", "Route status toggled.");
        } catch (Exception e) {
            redirectAttributes.addFlashAttribute("error", "Failed to update route status: " + e.getMessage());
        }
        return "redirect:/admin/dashboard?tab=routes";
    }

    @PostMapping("/route/delete/{id}")
    public String deleteRoute(@PathVariable("id") int id, HttpSession session, RedirectAttributes redirectAttributes) {
        if (!isAdmin(session)) return "redirect:/login";
        try {
            routeDao.deleteRoute(id);
            redirectAttributes.addFlashAttribute("success", "Route deleted successfully.");
        } catch (Exception e) {
            redirectAttributes.addFlashAttribute("error", "Delete failed: " + e.getMessage());
        }
        return "redirect:/admin/dashboard?tab=routes";
    }

    @PostMapping("/route/edit/{id}")
    public String editRoute(@PathVariable("id") int id,
                            @RequestParam("route_name") String routeName,
                            @RequestParam(value = "starting_point", required = false) String startingPoint,
                            @RequestParam(value = "source", required = false) String source,
                            @RequestParam("destination") String destination,
                            @RequestParam(value = "departure_time", defaultValue = "08:00 AM") String departureTime,
                            @RequestParam(value = "estimated_arrival_time", defaultValue = "09:00 AM") String estimatedArrivalTime,
                            @RequestParam(value = "status", defaultValue = "active") String status,
                            @RequestParam(value = "assigned_bus_id", required = false) Integer assignedBusId,
                            @RequestParam(value = "assigned_driver_id", required = false) Integer assignedDriverId,
                            @RequestParam(value = "total_distance_km", defaultValue = "0.0") BigDecimal distanceKm,
                            @RequestParam(value = "description", required = false) String description,
                            HttpSession session, RedirectAttributes redirectAttributes) {
        if (!isAdmin(session)) return "redirect:/login";
        try {
            String start = (startingPoint != null && !startingPoint.isBlank()) ? startingPoint.trim() : (source != null ? source.trim() : "");
            routeDao.updateRoute(id, routeName.trim(), start, destination.trim(), departureTime.trim(), estimatedArrivalTime.trim(), status, assignedBusId, assignedDriverId, description, distanceKm, "college");
            redirectAttributes.addFlashAttribute("success", "Route updated successfully.");
        } catch (Exception e) {
            redirectAttributes.addFlashAttribute("error", "Route update failed: " + e.getMessage());
        }
        return "redirect:/admin/dashboard?tab=routes";
    }

    @PostMapping("/stop/add")
    public String addStop(@RequestParam("route_id") int routeId,
                          @RequestParam("stop_name") String stopName,
                          @RequestParam("latitude") BigDecimal latitude,
                          @RequestParam("longitude") BigDecimal longitude,
                          @RequestParam(value = "stop_order", required = false) Integer stopOrder,
                          HttpSession session, RedirectAttributes redirectAttributes) {
        if (!isAdmin(session)) return "redirect:/login";
        try {
            routeDao.createStop(routeId, stopName.trim(), latitude, longitude, stopOrder);
            redirectAttributes.addFlashAttribute("success", "Stop added to route.");
        } catch (Exception e) {
            redirectAttributes.addFlashAttribute("error", "Failed to add stop: " + e.getMessage());
        }
        return "redirect:/admin/dashboard?tab=routes";
    }

    @PostMapping("/stop/delete/{id}")
    public String deleteStop(@PathVariable("id") int id, HttpSession session, RedirectAttributes redirectAttributes) {
        if (!isAdmin(session)) return "redirect:/login";
        try {
            routeDao.deleteStop(id);
            redirectAttributes.addFlashAttribute("success", "Stop removed.");
        } catch (Exception e) {
            redirectAttributes.addFlashAttribute("error", "Failed to delete stop: " + e.getMessage());
        }
        return "redirect:/admin/dashboard?tab=routes";
    }

    @PostMapping("/stop/edit/{id}")
    public String editStop(@PathVariable("id") int id,
                           @RequestParam("stop_name") String stopName,
                           @RequestParam("latitude") BigDecimal latitude,
                           @RequestParam("longitude") BigDecimal longitude,
                           @RequestParam(value = "stop_order", required = false) Integer stopOrder,
                           HttpSession session, RedirectAttributes redirectAttributes) {
        if (!isAdmin(session)) return "redirect:/login";
        try {
            routeDao.updateStop(id, stopName.trim(), latitude, longitude, stopOrder);
            redirectAttributes.addFlashAttribute("success", "Bus stop updated successfully.");
        } catch (Exception e) {
            redirectAttributes.addFlashAttribute("error", "Failed to update stop: " + e.getMessage());
        }
        return "redirect:/admin/dashboard?tab=routes";
    }

    @PostMapping("/trip/end/{id}")
    public String forceEndTrip(@PathVariable("id") int id, HttpSession session, RedirectAttributes redirectAttributes) {
        if (!isAdmin(session)) return "redirect:/login";
        try {
            tripDao.endTrip(id);
            redirectAttributes.addFlashAttribute("success", "Trip terminated by administrator.");
        } catch (Exception e) {
            redirectAttributes.addFlashAttribute("error", "Failed to terminate trip: " + e.getMessage());
        }
        return "redirect:/admin/dashboard?tab=trips";
    }

    // Reports Export
    @GetMapping("/reports/export-csv")
    public void exportTripsCsv(HttpSession session, HttpServletResponse response) throws IOException {
        if (!isAdmin(session)) {
            response.sendError(HttpServletResponse.SC_FORBIDDEN, "Unauthorized");
            return;
        }

        response.setContentType("text/csv");
        response.setHeader("Content-Disposition", "attachment; filename=\"pesitm_trips_report.csv\"");

        List<Trip> trips = tripDao.findAllTripsForReport();
        try (PrintWriter writer = response.getWriter()) {
            writer.println("Trip ID,Bus Number,Fleet Name,Driver Name,Driver Phone,Route Name,Source,Destination,Start Time,End Time,Status,Shift Notes");
            for (Trip t : trips) {
                writer.printf("\"#%d\",\"%s\",\"%s\",\"%s\",\"%s\",\"%s\",\"%s\",\"%s\",\"%s\",\"%s\",\"%s\",\"%s\"%n",
                        t.getId(),
                        escapeCsv(t.getBusNumber()),
                        escapeCsv(t.getBusName()),
                        escapeCsv(t.getDriverName()),
                        escapeCsv(t.getDriverPhone()),
                        escapeCsv(t.getRouteName()),
                        escapeCsv(t.getSource()),
                        escapeCsv(t.getDestination()),
                        t.getStartTime() != null ? t.getStartTime().toString() : "",
                        t.getEndTime() != null ? t.getEndTime().toString() : "In Progress",
                        escapeCsv(t.getStatus()),
                        escapeCsv(t.getNotes() != null ? t.getNotes() : "")
                );
            }
        }
    }

    private String escapeCsv(String val) {
        if (val == null) return "";
        return val.replace("\"", "\"\"");
    }
}
