package edu.pesit.bustracker.controller;

import edu.pesit.bustracker.dao.DriverDao;
import edu.pesit.bustracker.dao.ParentDao;
import edu.pesit.bustracker.dao.UserDao;
import edu.pesit.bustracker.model.Driver;
import edu.pesit.bustracker.model.Parent;
import edu.pesit.bustracker.model.User;
import edu.pesit.bustracker.service.CollegeStudentService;
import edu.pesit.bustracker.service.PasswordService;
import jakarta.servlet.http.HttpSession;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

import java.util.Map;

@Controller
public class AuthController {

    private final UserDao userDao;
    private final DriverDao driverDao;
    private final ParentDao parentDao;
    private final PasswordService passwordService;
    private final CollegeStudentService collegeStudentService;

    public AuthController(UserDao userDao, DriverDao driverDao, ParentDao parentDao,
                          PasswordService passwordService, CollegeStudentService collegeStudentService) {
        this.userDao = userDao;
        this.driverDao = driverDao;
        this.parentDao = parentDao;
        this.passwordService = passwordService;
        this.collegeStudentService = collegeStudentService;
    }

    @GetMapping("/")
    public String index(HttpSession session) {
        return "index";
    }

    @GetMapping("/login")
    public String showLogin(HttpSession session) {
        return "login";
    }

    @PostMapping("/login")
    public String handleLogin(@RequestParam("username") String username,
                              @RequestParam("password") String password,
                              HttpSession session,
                              RedirectAttributes redirectAttributes) {

        username = username != null ? username.trim() : "";
        password = password != null ? password.trim() : "";

        if (username.isEmpty() || password.isEmpty()) {
            redirectAttributes.addFlashAttribute("error", "Please enter both username and password.");
            return "redirect:/login";
        }

        User user = userDao.findByUsername(username);
        if (user == null) {
            user = userDao.findByEmail(username);
        }
        if (user == null) {
            user = userDao.findByPhone(username);
        }

        if (user == null || !user.getIsActive() || !passwordService.matches(password, user.getPasswordHash())) {
            redirectAttributes.addFlashAttribute("error", "Invalid username or password. Please try again.");
            return "redirect:/login";
        }

        // Store in session
        session.setAttribute("user_id", user.getId());
        session.setAttribute("username", user.getUsername());
        session.setAttribute("full_name", user.getFullName());
        session.setAttribute("role", user.getRole());

        // Cache driver id if driver
        if ("driver".equalsIgnoreCase(user.getRole())) {
            Driver driver = driverDao.findByUserId(user.getId());
            if (driver != null) {
                session.setAttribute("driver_id", driver.getId());
            } else {
                redirectAttributes.addFlashAttribute("error", "Driver profile not found. Please contact Admin.");
                session.invalidate();
                return "redirect:/login";
            }
        }

        // Cache parent id if parent
        if ("parent".equalsIgnoreCase(user.getRole())) {
            Parent parent = parentDao.findByUserId(user.getId());
            if (parent != null) {
                session.setAttribute("parent_id", parent.getId());
            } else {
                redirectAttributes.addFlashAttribute("error", "Parent profile not found. Please contact School Admin.");
                session.invalidate();
                return "redirect:/login";
            }
        }

        redirectAttributes.addFlashAttribute("success", "Welcome back, " + user.getFullName() + "!");

        return switch (user.getRole().toLowerCase()) {
            case "admin" -> "redirect:/admin/dashboard";
            case "driver" -> "redirect:/driver/dashboard";
            case "parent" -> "redirect:/school-pu/parent/dashboard";
            default -> "redirect:/student/dashboard";
        };
    }

    @GetMapping("/register")
    public String showRegister() {
        return "register";
    }

    @PostMapping("/register/request-otp")
    @ResponseBody
    public ResponseEntity<Map<String, Object>> requestRegistrationOtp(@RequestBody Map<String, Object> payload) {
        String identifier = str(payload.get("usn_or_student_id"));
        if (identifier.isEmpty()) identifier = str(payload.get("roll_number"));
        String fullName = str(payload.get("full_name"));
        String department = str(payload.get("department"));
        String yearOfStudy = str(payload.get("year_of_study"));
        String email = str(payload.get("email"));
        String phone = str(payload.get("phone"));

        Map<String, Object> res = collegeStudentService.requestVerificationOtp(
                identifier, fullName, department, yearOfStudy, email, phone);
        return Boolean.TRUE.equals(res.get("success"))
                ? ResponseEntity.ok(res)
                : ResponseEntity.badRequest().body(res);
    }

    @PostMapping("/register")
    public String handleRegister(@RequestParam(value = "username", required = false) String username,
                                 @RequestParam("full_name") String fullName,
                                 @RequestParam("email") String email,
                                 @RequestParam(value = "usn_or_student_id", required = false) String usnOrStudentId,
                                 @RequestParam(value = "roll_number", required = false) String rollNumber,
                                 @RequestParam("department") String department,
                                 @RequestParam("year_of_study") String yearOfStudy,
                                 @RequestParam("phone") String phone,
                                 @RequestParam("verification_code") String verificationCode,
                                 @RequestParam("password") String password,
                                 @RequestParam("confirm_password") String confirmPassword,
                                 RedirectAttributes redirectAttributes) {

        String identifier = (usnOrStudentId != null && !usnOrStudentId.isBlank()) ? usnOrStudentId : rollNumber;
        try {
            Map<String, Object> result = collegeStudentService.registerVerifiedStudent(
                    identifier, fullName, department, yearOfStudy, email, phone,
                    username, verificationCode, password, confirmPassword);

            if (!Boolean.TRUE.equals(result.get("success"))) {
                redirectAttributes.addFlashAttribute("error", String.valueOf(result.get("error")));
                redirectAttributes.addFlashAttribute("reg_full_name", fullName);
                redirectAttributes.addFlashAttribute("reg_identifier", identifier);
                redirectAttributes.addFlashAttribute("reg_department", department);
                redirectAttributes.addFlashAttribute("reg_year", yearOfStudy);
                redirectAttributes.addFlashAttribute("reg_email", email);
                redirectAttributes.addFlashAttribute("reg_phone", phone);
                redirectAttributes.addFlashAttribute("reg_username", username);
                return "redirect:/register";
            }

            String createdUsername = String.valueOf(result.get("username"));
            String usnStatus = String.valueOf(result.get("usn_status"));
            String statusNote = "USN Pending".equalsIgnoreCase(usnStatus)
                    ? " Status: USN Pending (you can submit your USN later inside the Student Portal)."
                    : " USN Status: Verified.";
            redirectAttributes.addFlashAttribute("success",
                    "Student Registration complete! Sign in with username '" + createdUsername + "' or your official email." + statusNote);
            return "redirect:/login";
        } catch (Exception e) {
            redirectAttributes.addFlashAttribute("error", "Registration failed: " + e.getMessage());
            return "redirect:/register";
        }
    }

    private static String str(Object o) {
        return o == null ? "" : String.valueOf(o).trim();
    }

    @GetMapping("/logout")
    public String logout(HttpSession session, RedirectAttributes redirectAttributes) {
        session.invalidate();
        redirectAttributes.addFlashAttribute("info", "You have been logged out successfully.");
        return "redirect:/";
    }
}
