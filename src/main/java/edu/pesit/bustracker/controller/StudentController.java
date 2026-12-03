package edu.pesit.bustracker.controller;

import edu.pesit.bustracker.dao.BusDao;
import edu.pesit.bustracker.dao.CollegeStudentDao;
import edu.pesit.bustracker.dao.RouteDao;
import edu.pesit.bustracker.model.Bus;
import edu.pesit.bustracker.model.Route;
import edu.pesit.bustracker.model.StudentRegistration;
import edu.pesit.bustracker.service.CollegeStudentService;
import jakarta.servlet.http.HttpSession;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

import java.util.List;
import java.util.Map;

@Controller
@RequestMapping("/student")
public class StudentController {

    private final BusDao busDao;
    private final RouteDao routeDao;
    private final CollegeStudentDao collegeStudentDao;
    private final CollegeStudentService collegeStudentService;

    public StudentController(BusDao busDao, RouteDao routeDao,
                             CollegeStudentDao collegeStudentDao,
                             CollegeStudentService collegeStudentService) {
        this.busDao = busDao;
        this.routeDao = routeDao;
        this.collegeStudentDao = collegeStudentDao;
        this.collegeStudentService = collegeStudentService;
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

        Integer userId = (Integer) session.getAttribute("user_id");
        StudentRegistration studentRegistration = (userId != null) ? collegeStudentDao.findRegistrationByUserId(userId) : null;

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
        model.addAttribute("student_registration", studentRegistration);
        model.addAttribute("student_name", session.getAttribute("full_name"));
        model.addAttribute("app_title", "TRANSITX-Real-Time bus Tracking and ETA System");
        model.addAttribute("college_name", "PES Institute of Technology (PESIT)");

        return "student_dashboard";
    }

    @PostMapping("/submit-usn")
    public String submitUsnLater(@RequestParam("usn") String usn,
                                 HttpSession session,
                                 RedirectAttributes redirectAttributes) {
        Integer userId = (Integer) session.getAttribute("user_id");
        String role = (String) session.getAttribute("role");
        if (userId == null || (!"student".equalsIgnoreCase(role) && !"admin".equalsIgnoreCase(role))) {
            redirectAttributes.addFlashAttribute("error", "Please sign in with your Student account to submit your USN.");
            return "redirect:/login";
        }

        Map<String, Object> result = collegeStudentService.submitStudentUsnLater(userId, usn);
        if (Boolean.TRUE.equals(result.get("success"))) {
            redirectAttributes.addFlashAttribute("success", String.valueOf(result.get("message")));
        } else {
            redirectAttributes.addFlashAttribute("error", String.valueOf(result.get("error")));
        }
        return "redirect:/student/dashboard";
    }
}
