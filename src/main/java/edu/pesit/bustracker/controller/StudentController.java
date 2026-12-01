package edu.pesit.bustracker.controller;

import edu.pesit.bustracker.dao.BusDao;
import edu.pesit.bustracker.dao.RouteDao;
import edu.pesit.bustracker.model.Bus;
import edu.pesit.bustracker.model.Route;
import jakarta.servlet.http.HttpSession;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

import java.util.List;

@Controller
@RequestMapping("/student")
public class StudentController {

    private final BusDao busDao;
    private final RouteDao routeDao;

    public StudentController(BusDao busDao, RouteDao routeDao) {
        this.busDao = busDao;
        this.routeDao = routeDao;
    }

    @GetMapping("/dashboard")
    public String dashboard(HttpSession session, Model model, RedirectAttributes redirectAttributes) {
        String role = (String) session.getAttribute("role");
        if (role == null) {
            session.setAttribute("role", "student");
            session.setAttribute("username", "student1");
            session.setAttribute("full_name", "Student / Commuter");
            role = "student";
        }

        if (!"student".equalsIgnoreCase(role) && !"admin".equalsIgnoreCase(role)) {
            redirectAttributes.addFlashAttribute("error", "Access Denied: You do not have permission to view this page.");
            return "redirect:/";
        }

        List<Bus> buses = busDao.findAllBuses(null).stream()
                .filter(b -> b.getCategory() == null || "college".equalsIgnoreCase(b.getCategory()))
                .filter(b -> b.getBusName() == null || (!b.getBusName().toLowerCase().contains("school") && !b.getBusName().toLowerCase().contains("pu ")))
                .toList();

        List<Route> routes = routeDao.findAllRoutes().stream()
                .filter(r -> r.getCategory() == null || "college".equalsIgnoreCase(r.getCategory()))
                .filter(r -> r.getRouteName() == null || (!r.getRouteName().toLowerCase().contains("school") && !r.getRouteName().toLowerCase().contains("pu ")))
                .toList();

        model.addAttribute("buses", buses);
        model.addAttribute("routes", routes);
        model.addAttribute("student_name", session.getAttribute("full_name"));
        model.addAttribute("app_title", "TRANSITX-Real-Time bus Tracking and ETA System");
        model.addAttribute("college_name", "PES Institute of Technology (PESIT)");

        return "student_dashboard";
    }
}
