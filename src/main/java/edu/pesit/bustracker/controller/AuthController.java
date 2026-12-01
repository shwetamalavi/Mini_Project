package edu.pesit.bustracker.controller;

import edu.pesit.bustracker.dao.DriverDao;
import edu.pesit.bustracker.dao.ParentDao;
import edu.pesit.bustracker.dao.UserDao;
import edu.pesit.bustracker.model.Driver;
import edu.pesit.bustracker.model.Parent;
import edu.pesit.bustracker.model.User;
import edu.pesit.bustracker.service.PasswordService;
import jakarta.servlet.http.HttpSession;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

@Controller
public class AuthController {

    private final UserDao userDao;
    private final DriverDao driverDao;
    private final ParentDao parentDao;
    private final PasswordService passwordService;

    public AuthController(UserDao userDao, DriverDao driverDao, ParentDao parentDao, PasswordService passwordService) {
        this.userDao = userDao;
        this.driverDao = driverDao;
        this.parentDao = parentDao;
        this.passwordService = passwordService;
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

    @PostMapping("/register")
    public String handleRegister(@RequestParam("username") String username,
                                 @RequestParam("full_name") String fullName,
                                 @RequestParam("email") String email,
                                 @RequestParam("roll_number") String rollNumber,
                                 @RequestParam(value = "department", defaultValue = "Computer Science") String department,
                                 @RequestParam(value = "phone", required = false) String phone,
                                 @RequestParam("password") String password,
                                 @RequestParam("confirm_password") String confirmPassword,
                                 RedirectAttributes redirectAttributes) {

        if (!password.equals(confirmPassword)) {
            redirectAttributes.addFlashAttribute("error", "Passwords do not match.");
            return "redirect:/register";
        }

        if (password.length() < 6) {
            redirectAttributes.addFlashAttribute("error", "Password must be at least 6 characters long.");
            return "redirect:/register";
        }

        if (userDao.findByUsername(username) != null) {
            redirectAttributes.addFlashAttribute("error", "Username already taken.");
            return "redirect:/register";
        }

        if (userDao.findByEmail(email) != null) {
            redirectAttributes.addFlashAttribute("error", "Email already registered.");
            return "redirect:/register";
        }

        try {
            String hash = passwordService.hashPassword(password);
            userDao.registerStudent(username, email, hash, fullName, rollNumber, department, phone);
            redirectAttributes.addFlashAttribute("success", "Registration successful! You can now log in.");
            return "redirect:/login";
        } catch (Exception e) {
            redirectAttributes.addFlashAttribute("error", "Registration failed: " + e.getMessage());
            return "redirect:/register";
        }
    }

    @GetMapping("/logout")
    public String logout(HttpSession session, RedirectAttributes redirectAttributes) {
        session.invalidate();
        redirectAttributes.addFlashAttribute("info", "You have been logged out successfully.");
        return "redirect:/";
    }
}
