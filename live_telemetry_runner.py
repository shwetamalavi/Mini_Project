import time
import math
import random
import pymysql

# Connect to college_bus_tracker database
def get_db():
    return pymysql.connect(
        host='localhost',
        user='root',
        password='123456',
        database='college_bus_tracker',
        autocommit=True
    )

# 16 Stops of Route 6: Tiptur (Manchenahalli Cross) -> PESITM Campus
ROUTE_6_STOPS = [
    (13.2225083, 76.5092400), # 1: Tiptur (Manchenahalli Cross)
    (13.2562000, 76.4785000), # 2: Tiptur KSRTC Bus Stand
    (13.3130000, 76.2570000), # 3: Arsikere KSRTC Bus Stand
    (13.4150000, 76.1680000), # 4: Banavara Junction (NH-69)
    (13.5530000, 76.0120000), # 5: Kadur KSRTC Bus Stand
    (13.6080000, 75.9720000), # 6: Birur Junction
    (13.7120000, 75.8150000), # 7: Tarikere Town Bus Stand
    (13.8526850, 75.7148728), # 8: Bhadravathi (Hutha Colony)
    (13.8435000, 75.7032000), # 9: Bhadravathi KSRTC Bus Stand
    (13.8820000, 75.6420000), # 10: Nidige Industrial Area Cross
    (13.9120000, 75.5780000), # 11: Vidyanagar Junction (Shivamogga)
    (13.9350000, 75.5715000), # 12: Gopi Circle (Nehru Road)
    (13.9474000, 75.5433000), # 13: Alkola Circle (Sagar Road)
    (13.9511000, 75.5350000), # 14: Navule Bypass / Ring Road Junction
    (13.9575000, 75.5195000), # 15: Kotegangoor Post
    (13.9615000, 75.5082000)  # 16: PESITM Campus Main Gate
]

# Stops of Route 1: Shivamogga KSRTC -> PESITM Campus
ROUTE_1_STOPS = [
    (13.9289900, 75.5680600),
    (13.9350000, 75.5715000),
    (13.9328000, 75.5630000),
    (13.9474000, 75.5433000),
    (13.9511000, 75.5350000),
    (13.9575000, 75.5195000),
    (13.9615000, 75.5082000)
]

def interpolate_points(stops, steps_per_segment=15):
    points = []
    for i in range(len(stops) - 1):
        p1 = stops[i]
        p2 = stops[i + 1]
        for s in range(steps_per_segment):
            t = s / float(steps_per_segment)
            lat = p1[0] + (p2[0] - p1[0]) * t
            lon = p1[1] + (p2[1] - p1[1]) * t
            points.append((lat, lon))
    points.append(stops[-1])
    return points

def calculate_bearing(lat1, lon1, lat2, lon2):
    y = math.sin(math.radians(lon2 - lon1)) * math.cos(math.radians(lat2))
    x = math.cos(math.radians(lat1)) * math.sin(math.radians(lat2)) - \
        math.sin(math.radians(lat1)) * math.cos(math.radians(lat2)) * math.cos(math.radians(lon2 - lon1))
    bearing = math.degrees(math.atan2(y, x))
    return (bearing + 360) % 360

TRAJECTORIES = {
    6: interpolate_points(ROUTE_6_STOPS, steps_per_segment=16),
    1: interpolate_points(ROUTE_1_STOPS, steps_per_segment=15),
    2: interpolate_points(ROUTE_1_STOPS, steps_per_segment=15),
    3: interpolate_points(ROUTE_1_STOPS, steps_per_segment=15),
    4: interpolate_points(ROUTE_1_STOPS, steps_per_segment=15),
    5: interpolate_points(ROUTE_6_STOPS[7:], steps_per_segment=15)
}

print(f"[Telemetry Runner] Initialized: Route 6 has {len(TRAJECTORIES[6])} waypoint coordinates.")

trip_indices = {}

def run_loop():
    while True:
        try:
            conn = get_db()
            with conn.cursor() as cur:
                cur.execute("SELECT id, bus_id, route_id FROM trips WHERE status = 'active'")
                active_trips = cur.fetchall()

                for trip_id, bus_id, route_id in active_trips:
                    traj = TRAJECTORIES.get(route_id, TRAJECTORIES[6])
                    idx = trip_indices.get(trip_id, 0)

                    p_curr = traj[idx]
                    p_next = traj[(idx + 1) % len(traj)]

                    heading = calculate_bearing(p_curr[0], p_curr[1], p_next[0], p_next[1])
                    speed = round(random.uniform(48.0, 58.0), 1)

                    # Update/Insert into bus_locations
                    cur.execute("""
                        INSERT INTO bus_locations (trip_id, bus_id, latitude, longitude, speed, heading, timestamp)
                        VALUES (%s, %s, %s, %s, %s, %s, NOW())
                    """, (trip_id, bus_id, p_curr[0], p_curr[1], speed, heading))

                    # Clean up old locations
                    cur.execute("""
                        DELETE FROM bus_locations 
                        WHERE trip_id = %s AND id < (SELECT min_id FROM (SELECT MAX(id) - 30 AS min_id FROM bus_locations WHERE trip_id = %s) AS tmp)
                    """, (trip_id, trip_id))

                    trip_indices[trip_id] = (idx + 1) % len(traj)

            conn.close()
        except Exception as err:
            print("[Telemetry Runner Error]:", err)

        time.sleep(3.0)

if __name__ == '__main__':
    run_loop()

