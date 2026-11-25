package app.utils;

import app.exceptions.ApiException;

import java.io.IOException;
import java.io.InputStream;
import java.util.Properties;

public class Utils {

    public static String getApplicationProperty(String key) {
        String value = System.getProperty(key);
        if (value == null || value.isBlank()) value = System.getenv(key);
        return value == null || value.isBlank()
                ? getPropertyValue(key, "config.properties")
                : value.trim();
    }

    public static String getPropertyValueOrDefault(String propName, String resourceName, String defaultValue) {
        try (InputStream is = Utils.class.getClassLoader().getResourceAsStream(resourceName)) {
            if (is == null) {
                return defaultValue;
            }

            Properties prop = new Properties();
            prop.load(is);
            String value = prop.getProperty(propName);
            return value == null || value.isBlank() ? defaultValue : value.trim();
        } catch (IOException ex) {
            return defaultValue;
        }
    }

    public static String getPropertyValue(String propName, String resourceName)  {
        try (InputStream is = Utils.class.getClassLoader().getResourceAsStream(resourceName)) {
            if (is == null) {
                throw new ApiException(500, String.format("Resource %s not found.", resourceName));
            }
            Properties prop = new Properties();
            prop.load(is);

            String value = prop.getProperty(propName);
            if (value != null) {
                return value.trim();  // Trim whitespace
            } else {
                throw new ApiException(500, String.format("Property %s not found in %s", propName, resourceName));
            }
        } catch (IOException ex) {
            throw new ApiException(500, String.format("Could not read property %s.", propName));
        }
    }
}
