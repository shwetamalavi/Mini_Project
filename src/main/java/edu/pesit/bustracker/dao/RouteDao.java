package edu.pesit.bustracker.dao;

import edu.pesit.bustracker.model.BusStop;
import edu.pesit.bustracker.model.Route;
import org.springframework.dao.EmptyResultDataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;

import java.math.BigDecimal;
import java.util.List;

@Repository
public class RouteDao {

    private final JdbcTemplate jdbcTemplate;

    public RouteDao(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    private final RowMapper<Route> routeRowMapper = (rs, rowNum) -> {
        Route r = new Route();
        r.setId(rs.getInt("id"));
        r.setRouteName(rs.getString("route_name"));
        r.setSource(rs.getString("source"));
        r.setDestination(rs.getString("destination"));
        try {
            String sp = rs.getString("starting_point");
            r.setStartingPoint(sp != null && !sp.isBlank() ? sp : rs.getString("source"));
        } catch (Exception ignored) {
            r.setStartingPoint(rs.getString("source"));
        }
        try {
            String dt = rs.getString("departure_time");
            if (dt != null && !dt.isBlank()) r.setDepartureTime(dt);
        } catch (Exception ignored) {}
        try {
            String at = rs.getString("estimated_arrival_time");
            if (at != null && !at.isBlank()) r.setEstimatedArrivalTime(at);
        } catch (Exception ignored) {}
        try {
            String st = rs.getString("status");
            if (st != null && !st.isBlank()) r.setStatus(st);
        } catch (Exception ignored) {}
        try {
            int bId = rs.getInt("assigned_bus_id");
            if (!rs.wasNull()) r.setAssignedBusId(bId);
        } catch (Exception ignored) {}
        try {
            int dId = rs.getInt("assigned_driver_id");
            if (!rs.wasNull()) r.setAssignedDriverId(dId);
        } catch (Exception ignored) {}
        try {
            String bNum = rs.getString("assigned_bus_number");
            if (bNum != null) r.setAssignedBusNumber(bNum);
        } catch (Exception ignored) {}
        try {
            String bName = rs.getString("assigned_bus_name");
            if (bName != null) r.setAssignedBusName(bName);
        } catch (Exception ignored) {}
        try {
            String dName = rs.getString("assigned_driver_name");
            if (dName != null) r.setAssignedDriverName(dName);
        } catch (Exception ignored) {}
        try {
            String dPhone = rs.getString("assigned_driver_phone");
            if (dPhone != null) r.setAssignedDriverPhone(dPhone);
        } catch (Exception ignored) {}
        r.setDescription(rs.getString("description"));
        r.setTotalDistanceKm(rs.getBigDecimal("total_distance_km"));
        try {
            String cat = rs.getString("category");
            if (cat != null) r.setCategory(cat);
        } catch (Exception ignored) {}
        if (rs.getTimestamp("created_at") != null) {
            r.setCreatedAt(rs.getTimestamp("created_at").toLocalDateTime());
        }
        return r;
    };

    private static final String BASE_ROUTE_QUERY = """
        SELECT r.*,
               b.bus_number AS assigned_bus_number,
               b.bus_name AS assigned_bus_name,
               u.full_name AS assigned_driver_name,
               d.phone AS assigned_driver_phone
        FROM routes r
        LEFT JOIN buses b ON r.assigned_bus_id = b.id
        LEFT JOIN drivers d ON r.assigned_driver_id = d.id
        LEFT JOIN users u ON d.user_id = u.id
    """;

    private final RowMapper<BusStop> stopRowMapper = (rs, rowNum) -> {
        BusStop s = new BusStop();
        s.setId(rs.getInt("id"));
        s.setRouteId(rs.getInt("route_id"));
        s.setStopName(rs.getString("stop_name"));
        s.setLatitude(rs.getBigDecimal("latitude"));
        s.setLongitude(rs.getBigDecimal("longitude"));
        s.setStopOrder(rs.getInt("stop_order"));
        if (rs.getTimestamp("created_at") != null) {
            s.setCreatedAt(rs.getTimestamp("created_at").toLocalDateTime());
        }
        return s;
    };

    public List<Route> findAllRoutes() {
        String sql = BASE_ROUTE_QUERY + " ORDER BY r.id ASC";
        List<Route> routes = jdbcTemplate.query(sql, routeRowMapper);
        for (Route r : routes) {
            r.setStops(findStopsByRouteId(r.getId()));
        }
        return routes;
    }

    public List<Route> findActiveRoutes() {
        String sql = BASE_ROUTE_QUERY + " WHERE r.status = 'active' ORDER BY r.id ASC";
        List<Route> routes = jdbcTemplate.query(sql, routeRowMapper);
        for (Route r : routes) {
            r.setStops(findStopsByRouteId(r.getId()));
        }
        return routes;
    }

    public Route findById(Integer id) {
        String sql = BASE_ROUTE_QUERY + " WHERE r.id = ?";
        try {
            Route r = jdbcTemplate.queryForObject(sql, routeRowMapper, id);
            if (r != null) {
                r.setStops(findStopsByRouteId(r.getId()));
            }
            return r;
        } catch (EmptyResultDataAccessException e) {
            return null;
        }
    }

    public void createRoute(String routeName, String source, String destination, String description, BigDecimal distanceKm) {
        createRoute(routeName, source, destination, "08:00 AM", "09:00 AM", "active", null, null, description, distanceKm, "college");
    }

    public void createRoute(String routeName, String source, String destination, String description, BigDecimal distanceKm, String category) {
        createRoute(routeName, source, destination, "08:00 AM", "09:00 AM", "active", null, null, description, distanceKm, category);
    }

    public int createRoute(String routeName, String startingPoint, String destination,
                           String departureTime, String estimatedArrivalTime, String status,
                           Integer assignedBusId, Integer assignedDriverId,
                           String description, BigDecimal distanceKm, String category) {
        String sql = """
            INSERT INTO routes (route_name, source, starting_point, destination, departure_time,
                                estimated_arrival_time, status, assigned_bus_id, assigned_driver_id,
                                description, total_distance_km, category)
            VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
        """;
        org.springframework.jdbc.support.KeyHolder keyHolder = new org.springframework.jdbc.support.GeneratedKeyHolder();
        jdbcTemplate.update(con -> {
            var ps = con.prepareStatement(sql, java.sql.Statement.RETURN_GENERATED_KEYS);
            ps.setString(1, routeName);
            ps.setString(2, startingPoint);
            ps.setString(3, startingPoint);
            ps.setString(4, destination);
            ps.setString(5, departureTime != null && !departureTime.isBlank() ? departureTime : "08:00 AM");
            ps.setString(6, estimatedArrivalTime != null && !estimatedArrivalTime.isBlank() ? estimatedArrivalTime : "09:00 AM");
            ps.setString(7, status != null && !status.isBlank() ? status : "active");
            if (assignedBusId != null) ps.setInt(8, assignedBusId); else ps.setNull(8, java.sql.Types.INTEGER);
            if (assignedDriverId != null) ps.setInt(9, assignedDriverId); else ps.setNull(9, java.sql.Types.INTEGER);
            ps.setString(10, description);
            ps.setBigDecimal(11, distanceKm != null ? distanceKm : BigDecimal.ZERO);
            ps.setString(12, category != null ? category.toLowerCase() : "college");
            return ps;
        }, keyHolder);

        Number k = keyHolder.getKey();
        int routeId = k != null ? k.intValue() : 0;

        syncRouteAssignments(routeId, assignedBusId, assignedDriverId);
        return routeId;
    }

    public void updateRoute(int id, String routeName, String source, String destination, String description, BigDecimal distanceKm) {
        updateRoute(id, routeName, source, destination, "08:00 AM", "09:00 AM", "active", null, null, description, distanceKm, "college");
    }

    public void updateRoute(int id, String routeName, String source, String destination, String description, BigDecimal distanceKm, String category) {
        updateRoute(id, routeName, source, destination, "08:00 AM", "09:00 AM", "active", null, null, description, distanceKm, category);
    }

    public void updateRoute(int id, String routeName, String startingPoint, String destination,
                            String departureTime, String estimatedArrivalTime, String status,
                            Integer assignedBusId, Integer assignedDriverId,
                            String description, BigDecimal distanceKm, String category) {
        String sql = """
            UPDATE routes
            SET route_name = ?, source = ?, starting_point = ?, destination = ?,
                departure_time = ?, estimated_arrival_time = ?, status = ?,
                assigned_bus_id = ?, assigned_driver_id = ?, description = ?,
                total_distance_km = ?, category = ?
            WHERE id = ?
        """;
        jdbcTemplate.update(sql,
            routeName, startingPoint, startingPoint, destination,
            departureTime != null && !departureTime.isBlank() ? departureTime : "08:00 AM",
            estimatedArrivalTime != null && !estimatedArrivalTime.isBlank() ? estimatedArrivalTime : "09:00 AM",
            status != null && !status.isBlank() ? status : "active",
            assignedBusId, assignedDriverId,
            description, distanceKm != null ? distanceKm : BigDecimal.ZERO,
            category != null ? category.toLowerCase() : "college",
            id
        );

        syncRouteAssignments(id, assignedBusId, assignedDriverId);
    }

    public void syncRouteAssignments(int routeId, Integer busId, Integer driverId) {
        // Clear previous associations for this route
        jdbcTemplate.update("UPDATE buses SET assigned_route_id = NULL WHERE assigned_route_id = ?", routeId);
        jdbcTemplate.update("UPDATE drivers SET assigned_route_id = NULL, assigned_bus_id = NULL WHERE assigned_route_id = ?", routeId);

        if (busId != null && busId > 0) {
            jdbcTemplate.update("UPDATE buses SET assigned_route_id = ? WHERE id = ?", routeId, busId);
        }
        if (driverId != null && driverId > 0) {
            jdbcTemplate.update("UPDATE drivers SET assigned_route_id = ?, assigned_bus_id = ? WHERE id = ?",
                routeId, (busId != null && busId > 0 ? busId : null), driverId);
        }
    }

    public void toggleRouteStatus(int id) {
        jdbcTemplate.update("UPDATE routes SET status = CASE WHEN status = 'active' THEN 'inactive' ELSE 'active' END WHERE id = ?", id);
    }

    public List<Route> findRoutesForSchoolAndPu() {
        List<Route> routes = jdbcTemplate.query(BASE_ROUTE_QUERY + " WHERE r.category IN ('school', 'pu') ORDER BY r.id ASC", routeRowMapper);
        for (Route r : routes) {
            r.setStops(findStopsByRouteId(r.getId()));
        }
        return routes;
    }

    public int countSchoolAndPuRoutes() {
        Integer count = jdbcTemplate.queryForObject("SELECT COUNT(*) FROM routes WHERE category IN ('school', 'pu')", Integer.class);
        return count != null ? count : 0;
    }

    public void deleteRoute(int id) {
        jdbcTemplate.update("UPDATE buses SET assigned_route_id = NULL WHERE assigned_route_id = ?", id);
        jdbcTemplate.update("UPDATE drivers SET assigned_route_id = NULL, assigned_bus_id = NULL WHERE assigned_route_id = ?", id);
        jdbcTemplate.update("DELETE FROM bus_stops WHERE route_id = ?", id);
        jdbcTemplate.update("DELETE FROM routes WHERE id = ?", id);
    }

    public List<BusStop> findStopsByRouteId(int routeId) {
        String sql = "SELECT * FROM bus_stops WHERE route_id = ? ORDER BY stop_order ASC";
        return jdbcTemplate.query(sql, stopRowMapper, routeId);
    }

    public BusStop findStopById(int stopId) {
        String sql = "SELECT * FROM bus_stops WHERE id = ?";
        try {
            return jdbcTemplate.queryForObject(sql, stopRowMapper, stopId);
        } catch (EmptyResultDataAccessException e) {
            return null;
        }
    }

    public void createStop(int routeId, String stopName, BigDecimal lat, BigDecimal lon, Integer stopOrder) {
        if (stopOrder == null || stopOrder <= 0) {
            Integer maxOrder = jdbcTemplate.queryForObject(
                "SELECT COALESCE(MAX(stop_order), 0) FROM bus_stops WHERE route_id = ?",
                Integer.class,
                routeId
            );
            stopOrder = (maxOrder != null ? maxOrder : 0) + 1;
        }

        String sql = "INSERT INTO bus_stops (route_id, stop_name, latitude, longitude, stop_order) VALUES (?, ?, ?, ?, ?)";
        jdbcTemplate.update(sql, routeId, stopName, lat, lon, stopOrder);
    }

    public void updateStop(int stopId, String stopName, BigDecimal lat, BigDecimal lon, Integer stopOrder) {
        String sql = "UPDATE bus_stops SET stop_name = ?, latitude = ?, longitude = ?, stop_order = ? WHERE id = ?";
        jdbcTemplate.update(sql, stopName, lat, lon, stopOrder, stopId);
    }

    public void deleteStop(int stopId) {
        jdbcTemplate.update("DELETE FROM bus_stops WHERE id = ?", stopId);
    }

    public int countRoutes() {
        Integer count = jdbcTemplate.queryForObject("SELECT COUNT(*) FROM routes", Integer.class);
        return count != null ? count : 0;
    }
}
