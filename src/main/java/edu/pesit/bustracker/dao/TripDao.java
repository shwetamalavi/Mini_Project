package edu.pesit.bustracker.dao;

import edu.pesit.bustracker.model.Trip;
import org.springframework.dao.EmptyResultDataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.jdbc.support.KeyHolder;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

import java.sql.PreparedStatement;
import java.sql.Statement;
import java.util.List;

@Repository
public class TripDao {

    private final JdbcTemplate jdbcTemplate;

    public TripDao(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    private final RowMapper<Trip> tripRowMapper = (rs, rowNum) -> {
        Trip t = new Trip();
        t.setId(rs.getInt("id"));
        t.setBusId(rs.getInt("bus_id"));
        t.setDriverId(rs.getInt("driver_id"));
        t.setRouteId(rs.getInt("route_id"));
        if (rs.getTimestamp("start_time") != null) {
            t.setStartTime(rs.getTimestamp("start_time").toLocalDateTime());
        }
        if (rs.getTimestamp("end_time") != null) {
            t.setEndTime(rs.getTimestamp("end_time").toLocalDateTime());
        }
        t.setStatus(rs.getString("status"));
        t.setNotes(rs.getString("notes"));
        try {
            t.setBroadcasterSessionId(rs.getString("broadcaster_session_id"));
        } catch (Exception ignored) {
            t.setBroadcasterSessionId(null);
        }

        // Joined fields
        t.setBusNumber(rs.getString("bus_number"));
        t.setBusName(rs.getString("bus_name"));
        t.setDriverName(rs.getString("driver_name"));
        t.setDriverPhone(rs.getString("driver_phone"));
        t.setRouteName(rs.getString("route_name"));
        t.setSource(rs.getString("source"));
        t.setDestination(rs.getString("destination"));
        return t;
    };

    public Trip findActiveTripByDriver(int driverId) {
        String sql = """
            SELECT t.*, b.bus_number, b.bus_name, u.full_name AS driver_name, d.phone AS driver_phone,
                   r.route_name, r.source, r.destination
            FROM trips t
            JOIN buses b ON t.bus_id = b.id
            JOIN drivers d ON t.driver_id = d.id
            JOIN users u ON d.user_id = u.id
            JOIN routes r ON t.route_id = r.id
            WHERE t.driver_id = ? AND t.status = 'active'
            ORDER BY t.start_time DESC LIMIT 1
        """;
        try {
            return jdbcTemplate.queryForObject(sql, tripRowMapper, driverId);
        } catch (EmptyResultDataAccessException e) {
            return null;
        }
    }

    public Trip findById(int tripId) {
        String sql = """
            SELECT t.*, b.bus_number, b.bus_name, u.full_name AS driver_name, d.phone AS driver_phone,
                   r.route_name, r.source, r.destination
            FROM trips t
            JOIN buses b ON t.bus_id = b.id
            JOIN drivers d ON t.driver_id = d.id
            JOIN users u ON d.user_id = u.id
            JOIN routes r ON t.route_id = r.id
            WHERE t.id = ?
        """;
        try {
            return jdbcTemplate.queryForObject(sql, tripRowMapper, tripId);
        } catch (EmptyResultDataAccessException e) {
            return null;
        }
    }

    public Trip findActiveTripByBus(int busId) {
        String sql = """
            SELECT t.*, b.bus_number, b.bus_name, u.full_name AS driver_name, d.phone AS driver_phone,
                   r.route_name, r.source, r.destination
            FROM trips t
            JOIN buses b ON t.bus_id = b.id
            JOIN drivers d ON t.driver_id = d.id
            JOIN users u ON d.user_id = u.id
            JOIN routes r ON t.route_id = r.id
            WHERE t.bus_id = ? AND t.status = 'active'
            ORDER BY t.start_time DESC LIMIT 1
        """;
        try {
            return jdbcTemplate.queryForObject(sql, tripRowMapper, busId);
        } catch (EmptyResultDataAccessException e) {
            return null;
        }
    }

    public List<Trip> findAllActiveTrips() {
        String sql = """
            SELECT t.*, b.bus_number, b.bus_name, u.full_name AS driver_name, d.phone AS driver_phone,
                   r.route_name, r.source, r.destination
            FROM trips t
            JOIN buses b ON t.bus_id = b.id
            JOIN drivers d ON t.driver_id = d.id
            JOIN users u ON d.user_id = u.id
            JOIN routes r ON t.route_id = r.id
            WHERE t.status = 'active'
            ORDER BY t.start_time DESC
        """;
        return jdbcTemplate.query(sql, tripRowMapper);
    }

    @Transactional
    public Trip startTrip(int driverId, int busId, int routeId, String notes) {
        return startTrip(driverId, busId, routeId, notes, null);
    }

    @Transactional
    public Trip startTrip(int driverId, int busId, int routeId, String notes, String broadcasterSessionId) {
        // Prevent duplicate/simultaneous active trips for the same driver or bus; do NOT hijack an active broadcaster
        Trip existing = findActiveTripByDriver(driverId);
        if (existing != null) {
            throw new IllegalStateException("CONFLICT: Active trip #" + existing.getId()
                    + " is already running for your account on an active device. End that trip first.");
        }

        // Check if bus is already on an active trip by another driver
        Trip busTrip = findActiveTripByBus(busId);
        if (busTrip != null) {
            throw new IllegalStateException("CONFLICT: Selected bus is already running on active trip #"
                    + busTrip.getId() + ".");
        }

        String insertSql = "INSERT INTO trips (bus_id, driver_id, route_id, status, notes, broadcaster_session_id) VALUES (?, ?, ?, 'active', ?, ?)";
        KeyHolder keyHolder = new GeneratedKeyHolder();

        jdbcTemplate.update(con -> {
            PreparedStatement ps = con.prepareStatement(insertSql, Statement.RETURN_GENERATED_KEYS);
            ps.setInt(1, busId);
            ps.setInt(2, driverId);
            ps.setInt(3, routeId);
            ps.setString(4, notes);
            ps.setString(5, broadcasterSessionId);
            return ps;
        }, keyHolder);

        // Update driver status to 'on_trip'
        jdbcTemplate.update("UPDATE drivers SET status = 'on_trip' WHERE id = ?", driverId);

        return findActiveTripByDriver(driverId);
    }

    @Transactional
    public void endTrip(int tripId) {
        // Get driver id from trip
        Integer driverId = jdbcTemplate.queryForObject(
            "SELECT driver_id FROM trips WHERE id = ?",
            Integer.class,
            tripId
        );

        jdbcTemplate.update(
            "UPDATE trips SET status = 'completed', end_time = CURRENT_TIMESTAMP, broadcaster_session_id = NULL WHERE id = ?",
            tripId
        );

        if (driverId != null) {
            jdbcTemplate.update("UPDATE drivers SET status = 'available' WHERE id = ?", driverId);
        }
    }

    public int countActiveTrips() {
        Integer count = jdbcTemplate.queryForObject("SELECT COUNT(*) FROM trips WHERE status = 'active'", Integer.class);
        return count != null ? count : 0;
    }

    public int countCompletedTrips() {
        Integer count = jdbcTemplate.queryForObject("SELECT COUNT(*) FROM trips WHERE status = 'completed'", Integer.class);
        return count != null ? count : 0;
    }

    public int countTotalTrips() {
        Integer count = jdbcTemplate.queryForObject("SELECT COUNT(*) FROM trips", Integer.class);
        return count != null ? count : 0;
    }

    public List<Trip> findAllTripsForReport() {
        String sql = """
            SELECT t.*, b.bus_number, b.bus_name, u.full_name AS driver_name, d.phone AS driver_phone,
                   r.route_name, r.source, r.destination
            FROM trips t
            JOIN buses b ON t.bus_id = b.id
            JOIN drivers d ON t.driver_id = d.id
            JOIN users u ON d.user_id = u.id
            JOIN routes r ON t.route_id = r.id
            ORDER BY t.start_time DESC
        """;
        return jdbcTemplate.query(sql, tripRowMapper);
    }

    public List<Trip> findTripHistory(int limit) {
        String sql = """
            SELECT t.*, b.bus_number, b.bus_name, u.full_name AS driver_name, d.phone AS driver_phone,
                   r.route_name, r.source, r.destination
            FROM trips t
            JOIN buses b ON t.bus_id = b.id
            JOIN drivers d ON t.driver_id = d.id
            JOIN users u ON d.user_id = u.id
            JOIN routes r ON t.route_id = r.id
            ORDER BY t.start_time DESC
            LIMIT ?
        """;
        return jdbcTemplate.query(sql, tripRowMapper, limit);
    }

    public List<Trip> findTripHistoryByDriver(int driverId, int limit) {
        String sql = """
            SELECT t.*, b.bus_number, b.bus_name, u.full_name AS driver_name, d.phone AS driver_phone,
                   r.route_name, r.source, r.destination
            FROM trips t
            JOIN buses b ON t.bus_id = b.id
            JOIN drivers d ON t.driver_id = d.id
            JOIN users u ON d.user_id = u.id
            JOIN routes r ON t.route_id = r.id
            WHERE t.driver_id = ?
            ORDER BY t.start_time DESC
            LIMIT ?
        """;
        return jdbcTemplate.query(sql, tripRowMapper, driverId, limit);
    }
}
