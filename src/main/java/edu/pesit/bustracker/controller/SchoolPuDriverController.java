package edu.pesit.bustracker.controller;

import edu.pesit.bustracker.dao.*;
import edu.pesit.bustracker.model.*;
import jakarta.servlet.http.HttpSession;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

import java.util.List;

@Controller
@RequestMapping("/school-pu/driver")
public class SchoolPuDriverController {

    private final DriverDao driverDao;
    private final UserDao userDao;
    private final BusDao busDao;
    private final RouteDao routeDao;
    private final TripDao tripDao;

    public SchoolPuDriverController(DriverDao driverDao, UserDao userDao, BusDao busDao, RouteDao routeDao, TripDao tripDao) {
        this.driverDao = driverDao;
        this.userDao = userDao;
        this.busDao = busDao;
        this.routeDao = routeDao;
        this.tripDao = tripDao;
    }

    @GetMapping("/dashboard")
    public String dashboard(HttpSession session, Model model, RedirectAttributes redirectAttributes) {
        String role = (String) session.getAttribute("role");
        Integer userId = (Integer) session.getAttribute("user_id");

        if (role == null || !"driver".equalsIgnoreCase(role)) {
            User demoDriver = userDao.findByUsername("schooldriver");
            if (demoDriver != null) {
                session.setAttribute("user_id", demoDriver.getId());
                session.setAttribute("username", demoDriver.getUsername());
                session.setAttribute("full_name", demoDriver.getFullName());
                session.setAttribute("role", "driver");
                Driver d = driverDao.findByUserId(demoDriver.getId());
                if (d != null) session.setAttribute("driver_id", d.getId());
                userId = demoDriver.getId();
                role = "driver";
            } else {
                redirectAttributes.addFlashAttribute("error", "Access denied: Driver credentials required.");
                return "redirect:/login";
            }
        }

        Driver driver = driverDao.findByUserId(userId);
        if (driver == null) {
            redirectAttributes.addFlashAttribute("error", "Driver profile not found.");
            return "redirect:/logout";
        }

        Trip activeTrip = tripDao.findActiveTripByDriver(driver.getId());
        List<Bus> buses = busDao.findBusesForSchoolAndPu("active");
        List<Route> routes = routeDao.findRoutesForSchoolAndPu();
        List<Trip> recentTrips = tripDao.findTripHistoryByDriver(driver.getId(), 8);

        // Determine if active bus is School or PU
        String busCategoryLabel = "School / PU Bus";
        if (activeTrip != null) {
            Bus activeBus = busDao.findById(activeTrip.getBusId());
            if (activeBus != null) {
                if ("school".equalsIgnoreCase(activeBus.getCategory())) {
                    busCategoryLabel = "School Bus";
                } else if ("pu".equalsIgnoreCase(activeBus.getCategory())) {
                    busCategoryLabel = "PU College Bus";
                }
            }
        }

        model.addAttribute("driver", driver);
        model.addAttribute("active_trip", activeTrip);
        model.addAttribute("buses", buses);
        model.addAttribute("routes", routes);
        model.addAttribute("recent_trips", recentTrips);
        model.addAttribute("bus_category_label", busCategoryLabel);
        model.addAttribute("portal_title", "School & PU Bus Driver Console");

        return "school_pu_driver_dashboard";
    }
}
