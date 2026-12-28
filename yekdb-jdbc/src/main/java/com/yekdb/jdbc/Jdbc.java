package com.yekdb.jdbc;

import com.yekdb.client.YekdbClient;
import java.io.IOException;
import java.lang.reflect.*;
import java.math.BigDecimal;
import java.sql.*;
import java.util.*;

abstract class Jdbc implements InvocationHandler {
    boolean closed;
    abstract Object call(String name, Object[] args) throws SQLException;
    void close() throws SQLException { closed = true; }

    <T> T proxy(Class<T> type) {
        return type.cast(Proxy.newProxyInstance(getClass().getClassLoader(), new Class<?>[]{type}, this));
    }

    public Object invoke(Object self, Method method, Object[] args) throws SQLException {
        String name = method.getName();
        switch (name) {
            case "equals": return self == args[0];
            case "hashCode": return System.identityHashCode(self);
            case "toString": return "YEKDB " + getClass().getSimpleName();
            case "isClosed": return closed;
            case "close": if (!closed) close(); return null;
            case "isWrapperFor": return ((Class<?>) args[0]).isInstance(self);
            case "unwrap":
                if (((Class<?>) args[0]).isInstance(self)) return self;
                throw new SQLException("Unsupported wrapper");
        }
        if (closed) throw new SQLException("Closed " + getClass().getSimpleName());
        if (name.equals("getWarnings") || name.equals("clearWarnings")) return null;
        return call(name, args == null ? new Object[0] : args);
    }

    static final class Session extends Jdbc {
        final Connection handle = proxy(Connection.class);
        final Set<Query> queries = new HashSet<>();
        final YekdbClient client;
        boolean auto = true, active;

        Session(YekdbClient client) { this.client = client; }

        YekdbClient.Result send(String sql) throws SQLException {
            try { return client.execute(sql); }
            catch (YekdbClient.ServerError e) {
                throw new SQLException(e.getMessage(), e.code() == 4250 ? "42501" : "HY000", e.code(), e);
            } catch (IOException e) {
                close();
                throw new SQLException("Connection lost", "08006", e);
            }
        }

        void finish(String sql) throws SQLException {
            if (auto) throw new SQLException("Auto-commit enabled", "25000");
            if (active) {
                send(sql);
                active = false;
                queries.forEach(Query::reset);
            }
        }

        void close() throws SQLException {
            closed = true;
            List.copyOf(queries).forEach(Query::close);
            try { client.close(); }
            catch (IOException e) { throw new SQLException(e); }
        }

        Object call(String name, Object[] a) throws SQLException {
            switch (name) {
                case "createStatement": if (a.length == 0) return new Query(this, null).handle; break;
                case "prepareStatement": if (a.length == 1) return new Query(this, (String)a[0]).handle; break;
                case "getAutoCommit": return auto;
                case "setAutoCommit":
                    if (!auto && (boolean)a[0]) finish("COMMIT");
                    auto = (boolean)a[0];
                    return null;
                case "commit", "rollback":
                    if (a.length != 0) break;
                    finish(name.toUpperCase(Locale.ROOT));
                    return null;
            }
            throw new SQLFeatureNotSupportedException(name);
        }
    }

    static final class Query extends Jdbc {
        final Session session;
        final Parameters params;
        final Statement handle;
        Rows rows;
        int count = -1;

        Query(Session session, String sql) throws SQLException {
            this.session = session;
            params = sql == null ? null : new Parameters(sql);
            handle = params == null ? proxy(Statement.class) : proxy(PreparedStatement.class);
            session.queries.add(this);
        }

        void reset() {
            if (rows != null) rows.closed = true;
            rows = null;
            count = -1;
        }

        void close() {
            reset();
            closed = true;
            session.queries.remove(this);
        }

        Object call(String name, Object[] a) throws SQLException {
            switch (name) {
                case "getConnection": return session.handle;
                case "getUpdateCount": return count;
                case "getResultSet": return rows == null ? null : rows.handle;
                case "getMoreResults": reset(); return false;
                case "clearParameters": params.clear(); return null;
                case "setNull", "setString", "setObject", "setLong", "setInt", "setDouble",
                     "setFloat", "setShort", "setByte", "setBoolean", "setBigDecimal":
                    if (a.length != 2) break;
                    params.bind((int)a[0], name.equals("setNull") ? null : a[1]);
                    return null;
                case "execute", "executeQuery", "executeUpdate":
                    if (a.length != (params == null ? 1 : 0)) break;
                    String sql = params == null ? (String)a[0] : params.render();
                    if (sql == null || sql.isBlank()) throw new SQLException("Missing SQL");
                    reset();
                    if (!session.auto && !session.active) {
                        session.send("BEGIN");
                        session.active = true;
                    }
                    var result = session.send(sql);
                    if (result.summary().columns().isEmpty()) count = result.summary().affectedRows();
                    else rows = new Rows(this, result);
                    if (name.equals("execute")) return rows != null;
                    if (name.equals("executeQuery") && rows != null) return rows.handle;
                    if (name.equals("executeUpdate") && rows == null) return count;
                    throw new SQLException("Unexpected result for " + name);
            }
            throw new SQLFeatureNotSupportedException(name);
        }
    }

    static final class Rows extends Jdbc {
        final ResultSet handle = proxy(ResultSet.class);
        final Query query;
        final YekdbClient.Result result;
        final List<YekdbClient.Column> columns;
        int row = -1;
        boolean wasNull;

        Rows(Query query, YekdbClient.Result result) {
            this.query = query;
            this.result = result;
            columns = result.summary().columns();
        }

        int index(Object key) throws SQLException {
            if (key instanceof Integer i && i > 0 && i <= columns.size()) return i - 1;
            if (key instanceof String label)
                for (int i = 0; i < columns.size(); i++)
                    if (columns.get(i).name().equalsIgnoreCase(label)) return i;
            throw new SQLException("Unknown column " + key, "07009");
        }

        Object call(String name, Object[] a) throws SQLException {
            switch (name) {
                case "next": return row < result.rows().size() && ++row < result.rows().size();
                case "getRow": return row >= result.rows().size() ? 0 : row + 1;
                case "getStatement": return query.handle;
                case "wasNull": return wasNull;
                case "findColumn": return index(a[0]) + 1;
                case "getType": return ResultSet.TYPE_FORWARD_ONLY;
                case "getConcurrency": return ResultSet.CONCUR_READ_ONLY;
                case "getMetaData": return new Metadata(this).proxy(ResultSetMetaData.class);
            }
            if (a.length != 1 || !name.startsWith("get")) throw new SQLFeatureNotSupportedException(name);
            if (row < 0 || row >= result.rows().size()) throw new SQLException("No current row", "24000");
            String value = result.rows().get(row).get(index(a[0]));
            wasNull = value == null;
            try {
                return switch (name) {
                    case "getString", "getObject" -> value;
                    case "getInt" -> wasNull ? 0 : Integer.parseInt(value);
                    case "getLong" -> wasNull ? 0L : Long.parseLong(value);
                    case "getDouble" -> wasNull ? 0d : Double.parseDouble(value);
                    case "getFloat" -> wasNull ? 0f : Float.parseFloat(value);
                    case "getBigDecimal" -> wasNull ? null : new BigDecimal(value);
                    case "getBoolean" -> "1".equals(value) || Boolean.parseBoolean(value);
                    default -> throw new SQLFeatureNotSupportedException(name);
                };
            } catch (NumberFormatException e) { throw new SQLException("Invalid numeric value", "22018", e); }
        }
    }

    static final class Metadata extends Jdbc {
        final Rows rows;
        Metadata(Rows rows) { this.rows = rows; }

        Object call(String name, Object[] a) throws SQLException {
            return switch (name) {
                case "getColumnCount" -> rows.columns.size();
                case "getColumnName", "getColumnLabel" -> rows.columns.get(rows.index(a[0])).name();
                case "getColumnTypeName" -> rows.columns.get(rows.index(a[0])).type();
                case "getColumnType" -> { rows.index(a[0]); yield Types.VARCHAR; }
                default -> throw new SQLFeatureNotSupportedException(name);
            };
        }
    }
}
