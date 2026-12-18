package hospital.server;

import hospital.data.ConfigManager;
import hospital.data.Database;

/** Starts the local hospital server: java hospital.server.ServerMain [port] */
public final class ServerMain {

    public static void main(String[] args) throws Exception {
        int port = args.length > 0 ? Integer.parseInt(args[0]) : 8765;
        Database.initializeSchema();
        HospitalServer server = new HospitalServer(port);
        server.start();
        System.out.println("Hospital server running on http://127.0.0.1:" + port + "  (Ctrl+C to stop)");
    }
}
