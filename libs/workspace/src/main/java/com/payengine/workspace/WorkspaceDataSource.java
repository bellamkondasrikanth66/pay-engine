package com.payengine.workspace;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.SQLException;

import javax.sql.DataSource;

import org.springframework.jdbc.datasource.DelegatingDataSource;

/**
 * Tells the database which workspace a connection is used for, every time one is taken from the
 * pool. A connection therefore never keeps the workspace of the request that had it before.
 */
class WorkspaceDataSource extends DelegatingDataSource {

    WorkspaceDataSource(DataSource pool) {
        super(pool);
    }

    @Override
    public Connection getConnection() throws SQLException {
        return prepare(super.getConnection());
    }

    @Override
    public Connection getConnection(String username, String password) throws SQLException {
        return prepare(super.getConnection(username, password));
    }

    private static Connection prepare(Connection connection) throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement(
                "SELECT set_config('payengine.workspace', ?, FALSE)")) {
            statement.setString(1, WorkspaceContext.databaseSetting());
            statement.execute();
            return connection;
        }
        catch (SQLException | RuntimeException ex) {
            connection.close();
            throw ex;
        }
    }

    /** Lets Spring Boot find the pool, for example to migrate the same database with another login. */
    @Override
    public <T> T unwrap(Class<T> type) throws SQLException {
        return type == DataSource.class ? type.cast(getTargetDataSource()) : super.unwrap(type);
    }
}
