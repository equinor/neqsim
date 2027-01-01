package neqsim.util.database;

import edu.umd.cs.findbugs.annotations.SuppressFBWarnings;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.URL;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Properties;
import java.util.zip.GZIPInputStream;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.h2.jdbc.JdbcSQLSyntaxErrorException;

/**
 * NeqSimDataBase class.
 *
 * @author Even Solbraa
 * @version Dec 2018
 */
public class NeqSimDataBase extends NeqSimDatabaseBase {
  /** Serialization version UID. */
  private static final long serialVersionUID = 1000;
  /** Logger object for class. */
  static Logger logger = LogManager.getLogger(NeqSimDataBase.class);

  /** Constant <code>dataBasePath=""</code>. */
  public static String dataBasePath = "";

  private static boolean createTemporaryTables = false;

  private static String username = "remote";
  private static String password = "remote";

  /** Classpath resource for the standard component table. */
  private static final String STANDARD_COMP_RESOURCE = "data/COMP.csv";
  /** Classpath resource for the compressed extended component table. */
  private static final String EXTENDED_COMP_RESOURCE = "data/COMP_EXT.csv.gz";
  /** Legacy uncompressed classpath path for the extended component table. */
  private static final String LEGACY_EXTENDED_COMP_RESOURCE = "data/COMP_EXT.csv";
  /** URL of the default in-memory thermodynamic database. */
  private static final String EMBEDDED_URL = "jdbc:h2:mem:neqsimthermodatabase";
  /** URL used to retain the populated database between connections. */
  private static final String EMBEDDED_PERSISTENT_URL = EMBEDDED_URL + ";DB_CLOSE_DELAY=-1";
  /** Columns of the component table that hold parameters for the CPA equations of state. */
  private static final String CPA_COLUMNS = "associationsites,associationscheme,racketZCPA,volcorrCPA_T,"
      + "associationboundingvolume_SRK,associationenergy,aCPA_SRK,bCPA_SRK,mCPA_SRK,aCPA_PR,bCPA_PR,mCPA_PR,"
      + "associationboundingvolume_PR";
  /** Columns of the component table that hold the volume shift and fitted alpha functions of cubic equations. */
  private static final String CUBIC_COLUMNS = "RACKETZ,MC1,MC2,MC3,TwuCoon1,TwuCoon2,TwuCoon3,"
      + "SCHWARTZENTRUBER1,SCHWARTZENTRUBER2,SCHWARTZENTRUBER3";
  private static String dataBaseType = "H2fromCSV";
  private static String connectionString = EMBEDDED_URL;
  /** True if h2 database has been initialized, i.e., populated with tables */
  private static volatile boolean h2IsInitialized = false;
  /** True while h2 database is being initialized. */
  private static volatile boolean h2IsInitalizing = false;
  // static String dataBaseType = "MSAccessUCanAccess";
  // public static String connectionString =
  // "jdbc:ucanaccess://C:/Users/esol/OneDrive -
  // Equinor/programming/neqsimdatabase/MSAccess/NeqSimDataBase.mdb;memory=true";

  /**
   * Constructor for NeqSimDataBase.
   */
  public NeqSimDataBase() {
    setDataBaseType(dataBaseType);
    initializeDatabaseConnection();
  }

  /** {@inheritDoc} */
  @Override
  protected Logger getLogger() {
    return logger;
  }

  /**
   * openConnection.
   *
   * @return a Connection object
   * @throws java.sql.SQLException if any.
   * @throws java.lang.ClassNotFoundException if any.
   */
  @Override
  public Connection openConnection() throws SQLException, ClassNotFoundException {
    javax.naming.InitialContext ctx = null;
    javax.sql.DataSource ds = null;
    try {
      if (System.getenv("NEQSIMTHERMODB_CS") != null) {
        Properties properties = new Properties();
        properties.setProperty("user", System.getenv("MYSQL_USER"));
        properties.setProperty("password", System.getenv("MYSQL_PASSWORD"));
        properties.setProperty("useSSL", "false");
        return DriverManager.getConnection(System.getenv("NEQSIMTHERMODB_CS"), properties);
      } else if (dataBaseType.equals("MSAccess")) {
        String dir = "";
        if (System.getProperty("NeqSim.home") == null) {
          dir = neqsim.util.util.FileSystemSettings.root + "\\programming\\NeqSimSourceCode\\java\\neqsim";
        } else {
          dir = System.getProperty("NeqSim.home");
        }
        return DriverManager
            .getConnection("jdbc:odbc:DRIVER={Microsoft Access Driver (*.mdb)};DBQ=" + dir + "\\data\\NeqSimDatabase");
      } else if (dataBaseType.equals("H2fromCSV") || dataBaseType.equals("H2") || dataBaseType.equals("H2RT")) {
        return DriverManager.getConnection(connectionString, "sa", "");
      } else if (dataBaseType.equals("MSAccessUCanAccess")) {
        return DriverManager.getConnection(getConnectionString());
      } else if (dataBaseType.equals("mySQL") || dataBaseType.equals("mySQLNTNU") || dataBaseType.equals("Derby")) {
        return DriverManager.getConnection(getConnectionString(), username, password);
      } else if (dataBaseType.equals("mySQLNeqSimWeb")) {
        ctx = new javax.naming.InitialContext();
        ds = (javax.sql.DataSource) ctx.lookup("java:comp/env/jdbc/NeqsimThermoDatabase");
        return ds.getConnection();
      } else {
        return DriverManager.getConnection(getConnectionString());
      }
    } catch (Exception ex) {
      logger.error("error loading NeqSimDataBase... ", ex);
      throw new RuntimeException(ex);
    } finally {
      try {
        if (ctx != null) {
          ctx.close();
        }
      } catch (Exception ex) {
        logger.error(ex.getMessage(), ex);
      }
    }
  }

  /**
   * Execute query using executeQuery but do not return anything.
   *
   * @param sqlString Query to execute.
   */
  public void executeQuery(String sqlString) {
    try {
      ensureConnection();
      getStatement().executeQuery(sqlString);
    } catch (Exception ex) {
      logger.error("error in NeqSimDataBase ", ex);
      // TODO: should be checked against database type.
      logger.error("The database must be registered on the local DBMS to work.");
      throw new RuntimeException(ex);
    }
  }

  /**
   * Execute query using executeQuery and return ResultSet.
   *
   * @param sqlString Query to execute.
   * @return a ResultSet object
   */
  @Override
  public ResultSet getResultSet(String sqlString) {
    try {
      ensureConnection();
      return getStatement().executeQuery(sqlString);
    } catch (JdbcSQLSyntaxErrorException ex) {
      if (ex.getMessage().startsWith("Table ") && ex.getMessage().contains(" not found;")) {
        throw new RuntimeException(
            new neqsim.util.exception.NotInitializedException(this, "getResultSet", ex.getMessage()));
      }
      throw new RuntimeException(ex);
    } catch (Exception ex) {
      logger.error("error loading NeqSimbataBase ", ex);
      throw new RuntimeException(ex);
    }
  }

  /**
   * createTemporaryTables.
   *
   * @return the createTemporaryTables
   */
  public static boolean createTemporaryTables() {
    return createTemporaryTables;
  }

  /**
   * Setter for the field <code>createTemporaryTables</code>.
   *
   * @param createTemporaryTables the createTemporaryTables to set
   */
  public static void setCreateTemporaryTables(boolean createTemporaryTables) {
    NeqSimDataBase.createTemporaryTables = createTemporaryTables;
  }

  /**
   * Getter for the field <code>dataBaseType</code>.
   *
   * @return a {@link java.lang.String} object
   */
  public static String getDataBaseType() {
    return dataBaseType;
  }

  /**
   * Setter for the field <code>dataBaseType</code>.
   *
   * @param aDataBaseType a {@link java.lang.String} object
   */
  public static void setDataBaseType(String aDataBaseType) {
    setDataBaseType(aDataBaseType, null);
  }

  /**
   * Setter for the field <code>dataBaseType</code>.
   *
   * @param aDataBaseType a {@link java.lang.String} object
   * @param connectionString a {@link java.lang.String} object
   */
  public static void setDataBaseType(String aDataBaseType, String connectionString) {
    dataBaseType = aDataBaseType;

    // Fill tables from csv-files if not initialized and not currently being
    // initialized.
    synchronized (NeqSimDataBase.class) {
      if ("H2fromCSV".equals(dataBaseType) && !h2IsInitialized && !h2IsInitalizing) {
        initH2DatabaseFromCSVfiles();
      }
    }

    if (connectionString != null) {
      NeqSimDataBase.connectionString = connectionString;
    }

    try {
      if (dataBaseType.equals("MSAccess")) {
        Class.forName("sun.jdbc.odbc.JdbcOdbcDriver").getDeclaredConstructor().newInstance();
      } else if (dataBaseType.equals("H2fromCSV") || dataBaseType.equals("H2") || dataBaseType.equals("H2RT")) {
        Class.forName("org.h2.Driver");
      } else if (dataBaseType.equals("MSAccessUCanAccess")) {
        Class.forName("net.ucanaccess.jdbc.UcanaccessDriver");
      } else if (dataBaseType.equals("mySQL")) {
        Class.forName("com.mysql.cj.jdbc.Driver").getDeclaredConstructor().newInstance();
      } else if (dataBaseType.equals("mySQLNTNU")) {
        Class.forName("com.mysql.cj.jdbc.Driver").getDeclaredConstructor().newInstance();
      } else if (dataBaseType.equals("Derby")) {
        Class.forName("org.apache.derby.jdbc.EmbeddedDriver").getDeclaredConstructor().newInstance();
      } else if (dataBaseType.equals("oracle")) {
        Class.forName("oracle.jdbc.driver.OracleDriver").getDeclaredConstructor().newInstance();
      } else if (dataBaseType.equals("oracleST")) {
        Class.forName("oracle.jdbc.driver.OracleDriver").getDeclaredConstructor().newInstance();
      } else {
        Class.forName("sun.jdbc.odbc.JdbcOdbcDriver");
      }
    } catch (Exception ex) {
      logger.error("error loading database driver.. ", ex);
      throw new RuntimeException(ex);
    }
  }

  /**
   * Setter for the field <code>username</code>.
   *
   * @param aUsername the username to set
   */
  public static void setUsername(String aUsername) {
    username = aUsername;
  }

  /**
   * Setter for the field <code>password</code>.
   *
   * @param aPassword the password to set
   */
  public static void setPassword(String aPassword) {
    password = aPassword;
  }

  /**
   * Getter for the field <code>connectionString</code>.
   *
   * @return the connectionString
   */
  public static String getConnectionString() {
    return connectionString;
  }

  /**
   * Checks whether lookups use the default embedded thermodynamic database.
   *
   * @return true if the built-in H2 connection is in use without a connection override
   */
  public static boolean usesDefaultThermodynamicDatabase() {
    return System.getenv("NEQSIMTHERMODB_CS") == null && ("H2fromCSV".equals(dataBaseType) || "H2".equals(dataBaseType))
        && (EMBEDDED_URL.equals(connectionString) || EMBEDDED_PERSISTENT_URL.equals(connectionString));
  }

  /**
   * Setter for the field <code>connectionString</code>.
   *
   * @param aConnectionString the connectionString to set
   */
  public static void setConnectionString(String aConnectionString) {
    connectionString = aConnectionString;
  }

  /**
   * getComponentNames.
   *
   * @return an array of {@link java.lang.String} objects
   */
  public static String[] getComponentNames() {
    try (NeqSimDataBase database = new NeqSimDataBase();
        ResultSet dataSet = database.getResultSet("SELECT name FROM comp ORDER BY ID")) {
      List<String> names = new ArrayList<>();
      while (dataSet.next()) {
        names.add(dataSet.getString("name"));
      }
      return names.toArray(new String[0]);
    } catch (Exception ex) {
      throw new RuntimeException(ex);
    }
  }

  /**
   * Verify if database has a component.
   *
   * @param name Name of component to look for.
   * @return True if component is found.
   */
  public static boolean hasComponent(String name) {
    return containsComponent("comp", name);
  }

  /**
   * Verify if database has a component.
   *
   * @param name Name of component to look for.
   * @return True if component is found.
   */
  public static boolean hasTempComponent(String name) {
    return containsComponent("comptemp", name);
  }

  /**
   * Check whether a table contains a row with the given component name.
   *
   * <p>
   * The name is bound as a parameter rather than concatenated into the SQL text. Component names legitimately contain
   * apostrophes (the extended database has more than two thousand, such as {@code 4'-hydroxyacetophenone}), which
   * produced invalid SQL when concatenated.
   * </p>
   *
   * @param tableName Name of the table to query; must be a literal known to this class.
   * @param name Value to match against the NAME column.
   * @return true if a matching row exists
   */
  private static boolean containsComponent(String tableName, String name) {
    if (name == null) {
      return false;
    }
    String sql = "SELECT 1 FROM " + tableName + " WHERE NAME=?";
    try (NeqSimDataBase database = new NeqSimDataBase();
        java.sql.PreparedStatement statement = database.getConnection().prepareStatement(sql)) {
      statement.setString(1, name);
      statement.setMaxRows(1);
      try (ResultSet dataSet = statement.executeQuery()) {
        return dataSet.next();
      }
    } catch (Exception ex) {
      throw new RuntimeException(ex);
    }
  }

  /**
   * Drops and re-creates table from contents in default csv file.
   *
   * @param tableName Name of table to replace
   */
  public static void updateTable(String tableName) {
    String csvPath = "data/" + tableName + ".csv";
    if (NeqSimDataBase.class.getClassLoader().getResource(csvPath) == null) {
      String gzPath = csvPath + ".gz";
      if (NeqSimDataBase.class.getClassLoader().getResource(gzPath) != null) {
        updateTable(tableName, gzPath);
        return;
      }
    }
    updateTable(tableName, csvPath);
  }

  /**
   * Use extended component database.
   *
   * <p>
   * Switching the COMP table drops and recreates it, so if the underlying CSVREAD/CREATE TABLE step fails for any
   * reason (e.g. a corrupted resource stream or a JVM/H2 classloading issue), the COMP table can be left missing
   * entirely. That failure previously surfaced only later, as a confusing, unrelated "Table COMP not found" error the
   * next time any component was looked up. This method now verifies the table actually loaded before returning.
   * </p>
   *
   * @param useExtendedDatabase the use extended database
   */
  public static void useExtendedComponentDatabase(boolean useExtendedDatabase) {
    if (useExtendedDatabase) {
      loadExtendedComponentTable();
    } else {
      updateTable("COMP", "data/COMP.csv");
    }
    if (!tableIsUsable("COMP")) {
      throw new RuntimeException(new neqsim.util.exception.InvalidInputException("NeqSimDataBase",
          "useExtendedComponentDatabase", "useExtendedDatabase",
          "- failed to (re)load the COMP table (extended=" + useExtendedDatabase + "). The component "
              + "database is now unusable until useExtendedComponentDatabase or replaceTable('COMP', ...) "
              + "is called again successfully."));
    }
  }

  /**
   * Load the extended component table and merge standard components and optional columns.
   *
   * <p>
   * The standard resource is authoritative for shared neutral components. Existing extended rows retain their own ID
   * and COMPINDEX, while common pure-component fields are updated from the standard table. Ions retain their
   * electrolyte-specific extended properties, except for the existing reviewed formation and vapor-pressure corrections
   * and the heat capacity of amine ions. Newly added standard names are copied with fresh IDs. CSVREAD exposes columns
   * as strings, including optional identity metadata.
   * </p>
   */
  @SuppressFBWarnings(value = {"SQL_NONCONSTANT_STRING_PASSED_TO_EXECUTE",
      "SQL_PREPARED_STATEMENT_GENERATED_FROM_NONCONSTANT_STRING"}, justification = "Statements use only packaged classpath CSV URLs and quoted ResultSet metadata; no caller input reaches the generated SQL.")
  private static void loadExtendedComponentTable() {
    URL extended = NeqSimDataBase.class.getClassLoader().getResource(EXTENDED_COMP_RESOURCE);
    URL standard = NeqSimDataBase.class.getClassLoader().getResource(STANDARD_COMP_RESOURCE);
    if (extended == null || standard == null) {
      throw new IllegalStateException(
          "Extended component loading requires " + EXTENDED_COMP_RESOURCE + " and " + STANDARD_COMP_RESOURCE);
    }
    String source = "CSVREAD('file:" + escapeSqlLiteral(standard.toString()) + "')";
    try (CsvReadSource extendedCsv = openCsvReadSource(EXTENDED_COMP_RESOURCE, extended);
        NeqSimDataBase database = new NeqSimDataBase()) {
      String extendedSource = extendedCsv.sqlExpression();
      java.util.Set<String> extendedColumns = new java.util.HashSet<String>();
      try (ResultSet columns = database.getResultSet("SELECT * FROM " + extendedSource + " WHERE 1=0")) {
        java.sql.ResultSetMetaData metadata = columns.getMetaData();
        for (int i = 1; i <= metadata.getColumnCount(); i++) {
          extendedColumns.add(metadata.getColumnName(i));
        }
      }
      java.util.List<String> standardColumns = new java.util.ArrayList<String>();
      try (ResultSet columns = database.getResultSet("SELECT * FROM " + source + " WHERE 1=0")) {
        java.sql.ResultSetMetaData metadata = columns.getMetaData();
        for (int i = 1; i <= metadata.getColumnCount(); i++) {
          standardColumns.add(metadata.getColumnName(i));
        }
      }
      StringBuilder extraColumns = new StringBuilder();
      StringBuilder names = new StringBuilder();
      StringBuilder values = new StringBuilder();
      for (String column : standardColumns) {
        String quoted = "\"" + column.replace("\"", "\"\"") + "\"";
        if (!extendedColumns.contains(column)) {
          extraColumns.append(", CAST(NULL AS VARCHAR) AS ").append(quoted);
        }
        if (names.length() > 0) {
          names.append(',');
          values.append(',');
        }
        names.append(quoted);
        if ("ID".equalsIgnoreCase(column)) {
          values.append("(SELECT COALESCE(MAX(CAST(ID AS BIGINT)),0) FROM COMP) + ROW_NUMBER() OVER ()");
        } else {
          values.append("standard.").append(quoted);
        }
      }
      // Project missing columns during import. H2 otherwise copies the entire extended table for each ALTER.
      database.execute("DROP TABLE IF EXISTS COMP");
      // The PC-SAFT columns of the extended resource are copies of water and methane, not values for the component.
      // Load zero, which the SAFT models refuse. The update from the standard table below restores the real values.
      String saftColumns = "mSAFT,sigmaSAFT,epsikSAFT,associationboundingvolume_PCSAFT,associationenergy_PCSAFT";
      String emptySaftColumns = ", CAST('0' AS VARCHAR) AS " + saftColumns.replace(",", ", CAST('0' AS VARCHAR) AS ");
      database.execute("CREATE TABLE COMP AS SELECT * EXCEPT (" + saftColumns + "," + CPA_COLUMNS
          + ",DIPOLEMOMENT,VISCFACT,PARACHOR,PARACHOR_CPA," + CUBIC_COLUMNS + ")" + emptySaftColumns
          + cpaColumnsWithoutWaterCopies() + cubicColumnsWithoutWaterCopies() + transportColumnsWithoutWaterCopies()
          + parachorColumnsWithoutWaterCopies() + extraColumns + " FROM " + extendedSource);
      // The merge and property updates probe NAME for every standard component. Names need not be unique.
      database.execute("CREATE INDEX COMP_NAME_IDX ON COMP(NAME)");
      database.execute("INSERT INTO COMP (" + names + ") SELECT " + values + " FROM " + source
          + " standard WHERE NOT EXISTS (SELECT 1 FROM COMP extended WHERE extended.NAME=standard.NAME)");
      // Standard component properties also govern matching neutral names already in COMP_EXT.
      // Preserve the extended row's unique identity and leave electrolyte ion models alone.
      java.util.List<String> synchronizedColumns = new java.util.ArrayList<String>();
      StringBuilder setColumns = new StringBuilder();
      for (String column : standardColumns) {
        if ("ID".equalsIgnoreCase(column) || "COMPINDEX".equalsIgnoreCase(column) || "NAME".equalsIgnoreCase(column)) {
          continue;
        }
        if (setColumns.length() > 0) {
          setColumns.append(',');
        }
        setColumns.append('"').append(column.replace("\"", "\"\"")).append("\"=?");
        synchronizedColumns.add(column);
      }
      try (ResultSet canonical = database.getResultSet("SELECT * FROM " + source + " WHERE COMPTYPE<>'ion'");
          java.sql.PreparedStatement update = database.getConnection()
              .prepareStatement("UPDATE COMP SET " + setColumns + " WHERE NAME=?")) {
        while (canonical.next()) {
          for (int i = 0; i < synchronizedColumns.size(); i++) {
            update.setString(i + 1, canonical.getString(synchronizedColumns.get(i)));
          }
          update.setString(synchronizedColumns.size() + 1, canonical.getString("NAME"));
          update.addBatch();
        }
        update.executeBatch();
      }
      try (
          ResultSet scales = database.getResultSet("SELECT NAME,ECPA_DIAMETER_SCALE FROM " + source
              + " WHERE ECPA_DIAMETER_SCALE IS NOT NULL AND ECPA_DIAMETER_SCALE<>''");
          java.sql.PreparedStatement update = database.getConnection()
              .prepareStatement("UPDATE COMP SET ECPA_DIAMETER_SCALE=? WHERE NAME=?")) {
        while (scales.next()) {
          update.setString(1, scales.getString(2));
          update.setString(2, scales.getString(1));
          update.addBatch();
        }
        update.executeBatch();
      }
      // Amine ions carry the sensible heat of their amine. Without it, the heat of protonation would change with
      // temperature, because the neutral amine above has its heat capacity from the standard table.
      try (
          ResultSet heatCapacity = database.getResultSet("SELECT NAME,CPA,CPB,CPC,CPD,CPE FROM " + source
              + " WHERE COMPTYPE='ion' AND CAST(CPA AS DOUBLE PRECISION)<>0");
          java.sql.PreparedStatement update = database.getConnection()
              .prepareStatement("UPDATE COMP SET CPA=?,CPB=?,CPC=?,CPD=?,CPE=? WHERE NAME=?")) {
        while (heatCapacity.next()) {
          for (int i = 1; i <= 5; i++) {
            update.setString(i, heatCapacity.getString(i + 1));
          }
          update.setString(6, heatCapacity.getString("NAME"));
          update.addBatch();
        }
        update.executeBatch();
      }
      // Copy reviewed gas-phase formation data as a value/provenance pair. Never label an
      // unrelated extended-table placeholder as reviewed merely because the name matches.
      try (
          ResultSet formation = database.getResultSet("SELECT NAME,ENTHALPYOFFORMATION,FORMATIONENTHALPYSOURCE FROM "
              + source + " WHERE FORMATIONENTHALPYSOURCE IS NOT NULL AND FORMATIONENTHALPYSOURCE<>''");
          java.sql.PreparedStatement update = database.getConnection()
              .prepareStatement("UPDATE COMP SET ENTHALPYOFFORMATION=?,FORMATIONENTHALPYSOURCE=? WHERE NAME=?")) {
        while (formation.next()) {
          update.setString(1, formation.getString("ENTHALPYOFFORMATION"));
          update.setString(2, formation.getString("FORMATIONENTHALPYSOURCE"));
          update.setString(3, formation.getString("NAME"));
          update.addBatch();
        }
        update.executeBatch();
      }
      // Apply only the reviewed vapor-pressure corrections, preserving other extended-table data.
      String vaporColumns = "AntoineVapPresLiqType,ANTOINEA,ANTOINEB,ANTOINEC,ANTOINED,ANTOINEE";
      try (
          ResultSet corrections = database.getResultSet("SELECT NAME," + vaporColumns + " FROM " + source
              + " WHERE AntoineVapPresLiqType='none' OR NAME IN ('acetone','ammonia','H2S')");
          java.sql.PreparedStatement update = database.getConnection().prepareStatement(
              "UPDATE COMP SET AntoineVapPresLiqType=?,ANTOINEA=?,ANTOINEB=?,ANTOINEC=?,ANTOINED=?,ANTOINEE=? WHERE NAME=?")) {
        while (corrections.next()) {
          for (int i = 1; i <= 6; i++) {
            update.setString(i, corrections.getString(i + 1));
          }
          update.setString(7, corrections.getString("NAME"));
          update.addBatch();
        }
        update.executeBatch();
      }
    } catch (IOException ex) {
      throw new IllegalStateException("Failed to decompress " + EXTENDED_COMP_RESOURCE, ex);
    } catch (SQLException | RuntimeException ex) {
      throw new IllegalStateException("Failed to preserve standard components in the extended database", ex);
    }
  }

  /**
   * Selects the CPA columns of the extended resource, with zero where they are a copy of the values of water.
   *
   * <p>
   * About 76,000 rows of the extended resource hold the CPA parameters of water, with four association sites. With zero
   * the CPA models use the ordinary SRK or PR parameters from the critical data, as for methane and CO2. Rows with
   * their own values, such as glucose, are kept. The co-volume identifies the copies. Water itself is restored from the
   * standard table.
   * </p>
   *
   * @return SQL select items that start with a comma
   */
  private static String cpaColumnsWithoutWaterCopies() {
    StringBuilder items = new StringBuilder();
    for (String column : CPA_COLUMNS.split(",")) {
      items.append(", CASE WHEN bCPA_SRK='1.4515' THEN '0' ELSE ").append(column).append(" END AS ").append(column);
    }
    return items.toString();
  }

  /**
   * Selects the volume shift and alpha function columns of the extended resource, with zero where they are a copy of
   * the values of water.
   *
   * <p>
   * About 76,000 rows hold the whole set of water. With zero, the volume shift and the alpha function come from the
   * acentric factor of the component. The Rackett factor of water identifies the copies. Ions are left as they are, and
   * water is restored from the standard table.
   * </p>
   *
   * @return SQL select items that start with a comma
   */
  private static String cubicColumnsWithoutWaterCopies() {
    StringBuilder items = new StringBuilder();
    for (String column : CUBIC_COLUMNS.split(",")) {
      items.append(", CASE WHEN RACKETZ='0.235662374' AND COMPTYPE<>'ion' THEN '0' ELSE ").append(column)
          .append(" END AS ").append(column);
    }
    return items.toString();
  }

  /**
   * Selects the dipole moment and viscosity correction factor of the extended resource, with zero where both are those
   * of water.
   *
   * <p>
   * About 75,000 rows of the extended resource hold this pair as a placeholder. Zero leaves the polar and hydrogen
   * bonding terms out of the transport models, as for methane. Water itself is restored from the standard table.
   * </p>
   *
   * @return SQL select items that start with a comma
   */
  private static String transportColumnsWithoutWaterCopies() {
    String copy = ", CASE WHEN DIPOLEMOMENT='1.8' AND VISCFACT='0.076' THEN '0' ELSE ";
    return copy + "DIPOLEMOMENT END AS DIPOLEMOMENT" + copy + "VISCFACT END AS VISCFACT";
  }

  /**
   * Selects the parachors of the extended resource, with zero where they are a copy of the values of water.
   *
   * <p>
   * About 76,000 rows hold the parachor of water. Zero means that the value is not known. The surface tension
   * calculation then logs a warning instead of using the wrong value. Ions are left as they are, and water is restored
   * from the standard table.
   * </p>
   *
   * @return SQL select items that start with a comma
   */
  private static String parachorColumnsWithoutWaterCopies() {
    String copy = ", CASE WHEN PARACHOR='52.8786226' AND COMPTYPE<>'ion' THEN '0' ELSE ";
    return copy + "PARACHOR END AS PARACHOR" + copy + "PARACHOR_CPA END AS PARACHOR_CPA";
  }

  /**
   * Checks whether a table exists and contains at least one row.
   *
   * @param tableName Name of table to check.
   * @return true if the table exists and is readable, false otherwise.
   */
  private static boolean tableIsUsable(String tableName) {
    try (neqsim.util.database.NeqSimDataBase database = new neqsim.util.database.NeqSimDataBase();
        java.sql.ResultSet dataSet = database.getResultSet("SELECT COUNT(*) FROM " + tableName)) {
      return dataSet.next() && dataSet.getInt(1) > 0;
    } catch (Exception ex) {
      return false;
    }
  }

  /**
   * Drops and re-creates table from contents in csv file.
   *
   * @param tableName Name of table to replace
   * @param path Path to csv file to get table data from
   */
  public static void updateTable(String tableName, String path) {
    URL url = NeqSimDataBase.class.getClassLoader().getResource(path);
    if (url == null) {
      throw new RuntimeException(new neqsim.util.exception.InvalidInputException("NeqSimDataBase", "updateTable",
          "path", "- Resource " + path + " not found"));
    }
    CsvReadSource openedSource;
    try {
      openedSource = openCsvReadSource(path, url);
    } catch (IOException ex) {
      neqsim.util.exception.InvalidInputException invalidInputException = new neqsim.util.exception.InvalidInputException(
          "NeqSimDataBase", "updateTable", "path",
          "- Failed to decompress gzip resource " + path + ": " + ex.getMessage());
      invalidInputException.initCause(ex);
      throw new RuntimeException(invalidInputException);
    }
    try (CsvReadSource csvSource = openedSource; NeqSimDataBase database = new NeqSimDataBase()) {
      database.execute("DROP TABLE IF EXISTS " + tableName);
      String sqlString = "CREATE TABLE " + tableName + " AS SELECT * FROM " + csvSource.sqlExpression();
      database.execute(sqlString);
      if ("COMP".equalsIgnoreCase(tableName)
          && (EXTENDED_COMP_RESOURCE.equals(path) || LEGACY_EXTENDED_COMP_RESOURCE.equals(path))
          && database.getConnection().getMetaData().getURL().startsWith("jdbc:h2:")) {
        createLookupIndex(database, "CREATE INDEX COMP_NAME_IDX ON COMP(NAME)");
      }
      createInteractionIndex(database, tableName);
      // System.out.println("Updated table " + tableName + " from file: " + url.getPath());
    } catch (Exception ex) {
      logger.error("Failed updating table " + tableName, ex);
    }
  }

  /**
   * Returns whether a classpath resource path refers to a gzip-compressed file.
   *
   * @param path classpath resource path
   * @return true if {@code path} ends with {@code .gz} (case-insensitive)
   */
  private static boolean isGzipResource(String path) {
    return path.toLowerCase(Locale.ROOT).endsWith(".gz");
  }

  /**
   * Escapes single quotes for inclusion in a SQL string literal.
   *
   * @param literal raw string value
   * @return string with single quotes doubled
   */
  private static String escapeSqlLiteral(String literal) {
    return literal.replace("'", "''");
  }

  /**
   * Opens a classpath CSV resource as an H2 {@code CSVREAD} source, decompressing {@code .gz} resources to a temporary
   * file.
   *
   * @param path classpath resource path
   * @param url resolved classpath resource URL
   * @return closeable CSV source handle
   * @throws IOException if a gzip resource cannot be decompressed
   */
  private static CsvReadSource openCsvReadSource(String path, URL url) throws IOException {
    if (isGzipResource(path)) {
      Path tempFile = decompressGzipToTempFile(url);
      return new CsvReadSource("CSVREAD('" + escapeSqlLiteral(tempFile.toAbsolutePath().toString()) + "')", tempFile);
    }
    return new CsvReadSource("CSVREAD('file:" + escapeSqlLiteral(url.toString()) + "')", null);
  }

  /**
   * Decompresses a gzip classpath resource to a temporary CSV file.
   *
   * @param url resolved classpath resource URL
   * @return path to the temporary decompressed CSV file
   * @throws IOException if reading, decompressing, or writing fails
   */
  private static Path decompressGzipToTempFile(URL url) throws IOException {
    Path tempFile = null;
    try (InputStream raw = url.openStream(); GZIPInputStream gzip = new GZIPInputStream(raw)) {
      tempFile = Files.createTempFile("neqsim-db-", ".csv");
      try (OutputStream out = Files.newOutputStream(tempFile)) {
        gzip.transferTo(out);
      }
      return tempFile;
    } catch (IOException | RuntimeException ex) {
      if (tempFile != null) {
        try {
          Files.deleteIfExists(tempFile);
        } catch (IOException deleteEx) {
          ex.addSuppressed(deleteEx);
        }
      }
      throw ex;
    }
  }

  /**
   * Closeable H2 {@code CSVREAD} expression backed either by a classpath URL or a temporary decompressed file.
   *
   * @author NeqSim contributors
   * @version 1.0
   */
  private static final class CsvReadSource implements AutoCloseable {
    /** H2 {@code CSVREAD(...)} SQL expression. */
    private final String sqlExpression;
    /** Temporary decompressed file to delete on close, or {@code null} for plain CSV resources. */
    private final Path tempFile;

    /**
     * Creates a CSV read source.
     *
     * @param sqlExpression H2 {@code CSVREAD(...)} SQL expression
     * @param tempFile temporary file to delete when closed, or {@code null}
     */
    private CsvReadSource(String sqlExpression, Path tempFile) {
      this.sqlExpression = sqlExpression;
      this.tempFile = tempFile;
    }

    /**
     * Returns the H2 {@code CSVREAD(...)} SQL expression.
     *
     * @return SQL expression
     */
    private String sqlExpression() {
      return sqlExpression;
    }

    /**
     * Deletes any temporary decompressed file created for this source.
     */
    @Override
    public void close() {
      if (tempFile != null) {
        try {
          Files.deleteIfExists(tempFile);
        } catch (IOException ex) {
          logger.warn("Could not delete temporary CSV file {}", tempFile, ex);
        }
      }
    }
  }

  /**
   * Drops and re-creates table from contents in csv file.
   *
   * @param tableName Name of table to replace
   * @param path Path to csv file to
   */
  public static void replaceTable(String tableName, String path) {
    try (neqsim.util.database.NeqSimDataBase database = new neqsim.util.database.NeqSimDataBase()) {
      database.execute("DROP TABLE IF EXISTS " + tableName);
      String sqlString = "CREATE TABLE " + tableName + " AS SELECT * FROM CSVREAD('" + path + "')";
      database.execute(sqlString);
      createInteractionIndex(database, tableName);
    } catch (Exception ex) {
      logger.error("Failed updating table " + tableName + " from " + path, ex);
      // Restore a usable table (falling back to the bundled default CSV) so the database is not
      // left in a broken, table-missing state; the original failure is preserved as the cause
      // below instead of being replaced by a generic, potentially misleading message.
      updateTable(tableName);
      neqsim.util.exception.InvalidInputException invalidInputException = new neqsim.util.exception.InvalidInputException(
          "NeqSimDataBase", "replaceTable", "path",
          "- failed to load table " + tableName + " from " + path + ": " + ex.getMessage());
      invalidInputException.initCause(ex);
      throw new RuntimeException(invalidInputException);
    }
  }

  /**
   * Indexes the pair columns when an H2 interaction table is created or replaced.
   *
   * @param database database that owns the table
   * @param tableName name of the table just created
   */
  private static void createInteractionIndex(NeqSimDataBase database, String tableName) {
    if ("INTER".equalsIgnoreCase(tableName) && database.getConnection() instanceof org.h2.jdbc.JdbcConnection) {
      createLookupIndex(database, "CREATE INDEX INTER_PAIR_IDX ON INTER(COMP1, COMP2)");
    }
  }

  /**
   * Adds an optional index without treating a successfully loaded table as invalid if indexing fails.
   *
   * @param database database that owns the table
   * @param sql index definition
   */
  private static void createLookupIndex(NeqSimDataBase database, String sql) {
    try {
      database.getStatement().execute(sql);
    } catch (SQLException ex) {
      logger.warn("Could not create lookup index: {}", sql, ex);
    }
  }

  /**
   * initH2DatabaseFromCSVfiles.
   */
  public static void initH2DatabaseFromCSVfiles() {
    h2IsInitalizing = true;
    neqsim.util.database.NeqSimDataBase.connectionString = EMBEDDED_PERSISTENT_URL;
    neqsim.util.database.NeqSimDataBase.dataBaseType = "H2";

    try {
      updateTable("COMP");
      updateTable("INTER");
      updateTable("INTER_ECPA");
      updateTable("element");
      updateTable("ISO6976constants");
      updateTable("ISO6976constants2016");
      updateTable("STOCCOEFDATA");
      updateTable("REACTIONDATA");
      updateTable("REACTIONDATAPITZER");
      updateTable("REACTIONDATACPAMM");
      // Table ReactionKSPdata is not in use anywhere
      updateTable("ReactionKSPdata");
      updateTable("AdsorptionParameters");

      updateTable("UNIFACcomp");
      updateTable("UNIFACcompUMRPRU");
      updateTable("UNIFACcompUMRPRUMC");
      updateTable("UNIFACGroupParam");
      updateTable("UNIFACInterParam");

      updateTable("UNIFACInterParamA_UMR");
      updateTable("UNIFACInterParamA_UMRMC");
      updateTable("UNIFACInterParamA_UMRCPA");

      updateTable("UNIFACInterParamB");
      updateTable("UNIFACInterParamB_UMR");
      updateTable("UNIFACInterParamB_UMRMC");
      updateTable("UNIFACInterParamB_UMRCPA");

      updateTable("UNIFACInterParamC");
      updateTable("UNIFACInterParamC_UMR");
      updateTable("UNIFACInterParamC_UMRMC");
      updateTable("UNIFACInterParamC_UMRCPA");
      updateTable("MBWR32param");
      updateTable("COMPSALT");
      updateTable("PitzerParameters");
      updateTable("PIPEDATA");
      updateTable("REACTIONDATAKENTEISENBERG");

      // TODO: missing tables: ionicData,
      // purecomponentvapourpressures,
      // binarysystemviscosity, binaryliquiddiffusioncoefficientdata,
      // purecomponentconductivitydata, purecomponentdensity,
      // purecomponentsurfacetension2,
      // BinaryComponentSurfaceTension, purecomponentsurfacetension,
      // purecomponentviscosity,PureComponentVapourPressures
      // technicalrequirements, technicalrequirements_process, materialpipeproperties,
      // materialplateproperties, fittings, LuciaData, Luciadata8

      try (neqsim.util.database.NeqSimDataBase database = new neqsim.util.database.NeqSimDataBase()) {
        database.execute("CREATE TABLE comptemp AS SELECT * FROM comp");
        database.execute("CREATE TABLE intertemp AS SELECT * FROM inter");
      }

      h2IsInitialized = true;
    } catch (Exception ex) {
      logger.error(ex.getMessage(), ex);
    }
  }

  /**
   * Executes SQL using this wrapper's managed connection.
   *
   * @param sqlString SQL statement
   * @return true if execution produces a result set
   * @throws RuntimeException if SQL execution fails
   */
  public boolean execute(String sqlString) {
    return executeSql(sqlString);
  }
}
