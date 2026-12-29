package com.blockcolc.weather;
import org.json.*;
import java.io.*;
import java.net.HttpURLConnection;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.regex.Pattern;
import java.util.zip.GZIPInputStream;
final class QWeatherProtocol {
    private static final int MAX_COMPRESSED_RESPONSE_BYTES = 64 * 1024;
    private static final int MAX_DECOMPRESSED_RESPONSE_BYTES = 64 * 1024;
    private static final int MAX_ATTRIBUTIONS = 10;
    private static final int MAX_ATTRIBUTION_LENGTH = 2_048;
    private static final String LOCATION_CACHE_FILE = "qweather-last-location-v1";
    private static final Pattern QWEATHER_HOST = Pattern.compile(
        "^(?:[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?\\.)+qweatherapi\\.com$",
        Pattern.CASE_INSENSITIVE
    );
    private static final Pattern API_KEY = Pattern.compile("^[0-9a-f]{32}$", Pattern.CASE_INSENSITIVE);
    private static final String[] PRECIPITATION_TYPES = {"rain", "snow", "ice", "mixed", "none", "unknown"};

    static String decodeWeatherResponse(InputStream input, String contentEncoding) throws IOException {
        InputStream limitedInput = new CompressedByteLimitInputStream(input, MAX_COMPRESSED_RESPONSE_BYTES);
        InputStream decoded;
        String encoding = contentEncoding == null ? "identity" : contentEncoding.trim();
        if (encoding.isEmpty() || encoding.equalsIgnoreCase("identity")) {
            decoded = limitedInput;
        } else if (encoding.equalsIgnoreCase("gzip")) {
            try {
                decoded = new GZIPInputStream(limitedInput);
            } catch (IOException error) {
                try { limitedInput.close(); } catch (IOException ignored) {}
                throw error;
            }
        } else {
            try { limitedInput.close(); } catch (IOException ignored) {}
            throw new UnsupportedResponseEncodingException();
        }
        try (InputStream stream = decoded; ByteArrayOutputStream output = new ByteArrayOutputStream()) {
            byte[] buffer = new byte[8_192];
            int total = 0;
            int count;
            while ((count = stream.read(buffer)) != -1) {
                total += count;
                if (total > MAX_DECOMPRESSED_RESPONSE_BYTES) throw new ResponseTooLargeException();
                output.write(buffer, 0, count);
            }
            return new String(output.toByteArray(), StandardCharsets.UTF_8);
        }
    }

    private static final class CompressedByteLimitInputStream extends FilterInputStream {
        private final long maximumBytes;
        private long bytesRead;

        CompressedByteLimitInputStream(InputStream input, long maximumBytes) {
            super(input);
            this.maximumBytes = maximumBytes;
        }

        @Override
        public int read() throws IOException {
            if (bytesRead >= maximumBytes) {
                int extra = super.read();
                if (extra < 0) return -1;
                throw new ResponseTooLargeException();
            }
            int value = super.read();
            if (value >= 0) bytesRead++;
            return value;
        }

        @Override
        public int read(byte[] buffer, int offset, int length) throws IOException {
            if (length == 0) return 0;
            long remainingWithProbe = maximumBytes - bytesRead + 1;
            int allowed = (int) Math.min((long) length, Math.max(1L, remainingWithProbe));
            int count = super.read(buffer, offset, allowed);
            if (count < 0) return -1;
            bytesRead += count;
            if (bytesRead > maximumBytes) throw new ResponseTooLargeException();
            return count;
        }
    }

    static final class ResponseTooLargeException extends IOException {}

    static final class UnsupportedResponseEncodingException extends IOException {}

    static String mapHttpFailure(int responseCode, String errorBody) {
        String providerType = providerErrorType(errorBody);
        switch (providerType) {
            case "unauthorized": return "authentication_failed";
            case "security-restriction": return "security_restriction";
            case "invalid-host": return "invalid_host";
            case "no-credit": return "quota_exhausted";
            case "overdue": return "billing_issue";
            case "account-suspension": return "account_suspended";
            case "deprecated": return "api_deprecated";
            case "forbidden": return "access_denied";
            case "too-many-requests":
            case "over-monthly-limit": return "rate_limited";
            case "invalid-parameters":
            case "missing-parameters":
            case "no-such-location": return "request_invalid";
            case "not-found": return "api_path_not_found";
            case "data-not-available": return "provider_unavailable";
            default: break;
        }
        if (responseCode == HttpURLConnection.HTTP_UNAUTHORIZED) return "authentication_failed";
        if (responseCode == HttpURLConnection.HTTP_FORBIDDEN) return "access_denied";
        if (responseCode == HttpURLConnection.HTTP_NOT_FOUND) return "api_path_not_found";
        if (responseCode == 405 || responseCode == 400) return "request_invalid";
        if (responseCode == 429) return "rate_limited";
        if (responseCode >= 500) return "provider_unavailable";
        if (responseCode >= 400) return "request_invalid";
        return "request_failed";
    }

    private static String providerErrorType(String errorBody) {
        if (errorBody == null || errorBody.isEmpty()) return "";
        try {
            JSONObject response = new JSONObject(errorBody);
            JSONObject error = response.optJSONObject("error");
            String type = error == null ? "" : error.optString("type", "");
            int fragmentStart = type.lastIndexOf('#');
            if (fragmentStart >= 0 && fragmentStart < type.length() - 1) {
                return type.substring(fragmentStart + 1).trim().toLowerCase(Locale.ROOT);
            }
            int pathStart = type.lastIndexOf('/');
            if (pathStart >= 0 && pathStart < type.length() - 1) {
                return type.substring(pathStart + 1).trim().toLowerCase(Locale.ROOT);
            }
        } catch (JSONException | RuntimeException ignored) {
            // Do not expose or retain provider response text.
        }
        return "";
    }

    static boolean shouldUseCachedCoordinates(boolean locationPermissionGranted, Coordinates cachedCoordinates) {
        return locationPermissionGranted && cachedCoordinates != null
            && isUsableCoordinates(cachedCoordinates.latitude, cachedCoordinates.longitude);
    }

    static String encodeCachedCoordinates(double latitude, double longitude) {
        if (!isUsableCoordinates(latitude, longitude)) throw new IllegalArgumentException("Location is out of range");
        return formatCoordinate(latitude) + "," + formatCoordinate(longitude);
    }

    static Coordinates parseCachedCoordinates(String value) {
        if (value == null) return null;
        String[] parts = value.trim().split(",", -1);
        if (parts.length != 2) return null;
        try {
            double latitude = Double.parseDouble(parts[0]);
            double longitude = Double.parseDouble(parts[1]);
            return isUsableCoordinates(latitude, longitude) ? new Coordinates(latitude, longitude) : null;
        } catch (NumberFormatException ignored) {
            return null;
        }
    }

    static JSONObject mapResponse(String responseBody) {
        try {
            JSONObject response = new JSONObject(responseBody);
            JSONObject metadata = response.optJSONObject("metadata");
            JSONArray providerAttributions = metadata == null ? null : metadata.optJSONArray("attributions");
            JSONObject current = response.optJSONObject("current");
            // The v1 endpoint returns current conditions at the top level. Accept a
            // nested `current` object as a compatibility fallback for wrapped proxies.
            if (current == null) current = response;
            if (providerAttributions == null || current == null) return null;

            JSONArray attributions = new JSONArray();
            for (int index = 0; index < providerAttributions.length() && index < MAX_ATTRIBUTIONS; index++) {
                Object value = providerAttributions.opt(index);
                if (!(value instanceof String)) continue;
                String attribution = ((String) value).trim();
                if (!attribution.isEmpty() && attribution.length() <= MAX_ATTRIBUTION_LENGTH) attributions.put(attribution);
            }
            if (attributions.length() == 0) return null;

            JSONObject condition = current.optJSONObject("condition");
            if (condition == null) return null;
            String conditionText = condition.optString("text", "").trim();
            String conditionCode = condition.optString("code", "").trim();
            if (conditionText.isEmpty() || conditionText.length() > 120 || conditionCode.isEmpty() || conditionCode.length() > 16) {
                return null;
            }

            Double cloudCover = finiteNumber(current, "cloudCover");

            JSONObject currentResult = new JSONObject();
            currentResult.put("conditionText", conditionText);
            currentResult.put("conditionCode", conditionCode);
            if (cloudCover != null && cloudCover >= 0.0 && cloudCover <= 1.0) {
                currentResult.put("cloudCover", cloudCover);
            }

            JSONObject temperature = current.optJSONObject("temperature");
            Double temperatureValue = temperature == null ? null : finiteNumber(temperature, "value");
            if (temperatureValue != null) {
                String temperatureUnit = temperature.optString("unit", "").trim();
                if (temperatureUnit.equals("°C") || temperatureUnit.equalsIgnoreCase("C")) {
                    currentResult.put("temperatureC", temperatureValue);
                } else if (temperatureUnit.equals("°F") || temperatureUnit.equalsIgnoreCase("F")) {
                    currentResult.put("temperatureC", (temperatureValue - 32.0) * 5.0 / 9.0);
                }
            }

            Double humidity = finiteNumber(current, "humidity");
            if (humidity != null && humidity >= 0.0 && humidity <= 1.0) currentResult.put("humidity", humidity);

            JSONObject wind = current.optJSONObject("wind");
            JSONObject windSpeed = wind == null ? null : wind.optJSONObject("speed");
            Double windValue = windSpeed == null ? null : finiteNumber(windSpeed, "value");
            String windUnit = windSpeed == null ? "" : windSpeed.optString("unit", "").trim();
            if (windValue != null && windValue >= 0.0 && !windUnit.isEmpty() && windUnit.length() <= 16) {
                JSONObject mappedWind = new JSONObject();
                mappedWind.put("value", windValue);
                mappedWind.put("unit", windUnit);
                currentResult.put("windSpeed", mappedWind);
            }

            JSONObject precipitation = current.optJSONObject("precipitation");
            String precipitationType = precipitation == null ? "unknown" : precipitation.optString("type", "unknown").trim().toLowerCase(Locale.ROOT);
            if (!isPrecipitationType(precipitationType)) precipitationType = "unknown";
            currentResult.put("precipitationType", precipitationType);

            JSONObject intensity = precipitation == null ? null : precipitation.optJSONObject("intensity");
            Double intensityValue = intensity == null ? null : finiteNumber(intensity, "value");
            String intensityUnit = intensity == null ? "" : intensity.optString("unit", "").trim();
            if (intensityValue != null && intensityValue >= 0.0 && !intensityUnit.isEmpty() && intensityUnit.length() <= 16) {
                JSONObject mappedIntensity = new JSONObject();
                mappedIntensity.put("value", intensityValue);
                mappedIntensity.put("unit", intensityUnit);
                currentResult.put("precipitationIntensity", mappedIntensity);
            }

            JSONObject result = new JSONObject();
            result.put("status", "ok");
            result.put("current", currentResult);
            result.put("attributions", attributions);
            String observedAt = current.optString("obsTime", current.optString("observedTime", "")).trim();
            if (!observedAt.isEmpty() && observedAt.length() <= 64) result.put("observedAt", observedAt);
            return result;
        } catch (JSONException | RuntimeException ignored) {
            return null;
        }
    }

    private static Double finiteNumber(JSONObject object, String key) {
        Object raw = object.opt(key);
        if (!(raw instanceof Number)) return null;
        double value = ((Number) raw).doubleValue();
        return isFiniteNumber(value) ? value : null;
    }

    private static boolean isPrecipitationType(String type) {
        for (String supported : PRECIPITATION_TYPES) {
            if (supported.equals(type)) return true;
        }
        return false;
    }

    private static boolean isUsableCoordinates(double latitude, double longitude) {
        return isFiniteNumber(latitude) && isFiniteNumber(longitude)
            && latitude >= -90.0 && latitude <= 90.0
            && longitude >= -180.0 && longitude <= 180.0;
    }

    static boolean isValidQWeatherHost(String host) {
        return host != null && QWEATHER_HOST.matcher(host).matches();
    }

    static boolean isValidApiKey(String key) {
        return key != null && API_KEY.matcher(key).matches();
    }

    static String formatCoordinate(double coordinate) {
        if (!isFiniteNumber(coordinate) || coordinate < -180.0 || coordinate > 180.0) {
            throw new IllegalArgumentException("Coordinate is out of range");
        }
        return String.format(Locale.US, "%.2f", coordinate);
    }

    private static boolean isFiniteNumber(double value) {
        return !Double.isNaN(value) && !Double.isInfinite(value);
    }

    static String formatSha1Fingerprint(byte[] digest) {
        if (digest == null || digest.length != 20) throw new IllegalArgumentException("SHA-1 digest must be 20 bytes");
        StringBuilder result = new StringBuilder(59);
        for (int index = 0; index < digest.length; index++) {
            if (index > 0) result.append(':');
            int value = digest[index] & 0xff;
            result.append(Character.toUpperCase(Character.forDigit((value >>> 4) & 0x0f, 16)));
            result.append(Character.toUpperCase(Character.forDigit(value & 0x0f, 16)));
        }
        return result.toString();
    }

    static final class Coordinates {
        final double latitude;
        final double longitude;

        Coordinates(double latitude, double longitude) {
            this.latitude = latitude;
            this.longitude = longitude;
        }
    }
}
