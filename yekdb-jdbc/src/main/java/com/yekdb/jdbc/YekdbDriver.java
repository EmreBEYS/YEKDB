package com.yekdb.jdbc;

import com.yekdb.client.YekdbClient;
import java.io.IOException;
import java.net.URI;
import java.sql.*;
import java.util.Properties;
import java.util.logging.Logger;

public final class YekdbDriver implements Driver {
    static {
        try { DriverManager.registerDriver(new YekdbDriver()); }
        catch (SQLException e) { throw new ExceptionInInitializerError(e); }
    }

    public boolean acceptsURL(String url) { return url != null && url.startsWith("jdbc:yekdb://"); }

    public Connection connect(String url, Properties info) throws SQLException {
        if (!acceptsURL(url)) return null;
        try {
            URI uri = URI.create(url.substring(5));
            if (uri.getHost() == null || uri.getRawUserInfo() != null || uri.getQuery() != null
                    || uri.getFragment() != null || !uri.getPath().matches("/?([A-Za-z_][A-Za-z_0-9]*)?"))
                throw new SQLException("Invalid YEKDB URL", "08001");
            var client = new YekdbClient(uri.getHost(), uri.getPort() < 0 ? 7417 : uri.getPort());
            try {
                if (uri.getPath().length() > 1) client.execute("USE DATABASE " + uri.getPath().substring(1));
                return new Jdbc.Session(client).handle;
            } catch (IOException e) {
                client.close();
                throw e;
            }
        } catch (IOException | IllegalArgumentException e) {
            throw new SQLException("Cannot connect to YEKDB", "08001", e);
        }
    }

    public DriverPropertyInfo[] getPropertyInfo(String url, Properties info) { return new DriverPropertyInfo[0]; }
    public int getMajorVersion() { return 1; }
    public int getMinorVersion() { return 0; }
    public boolean jdbcCompliant() { return false; }
    public Logger getParentLogger() { return Logger.getLogger("com.yekdb.jdbc"); }
}
