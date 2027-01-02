package com.kayai.assistant.weather

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WeatherParsingTest {

    private val forecastJson = """
    {
      "timezone": "Asia/Kolkata",
      "current": {
        "time": "2027-01-01T07:15", "temperature_2m": 12.4, "apparent_temperature": 10.8,
        "relative_humidity_2m": 68, "precipitation": 0.0, "weather_code": 2,
        "cloud_cover": 38, "pressure_msl": 1013.2, "wind_speed_10m": 9.6,
        "wind_direction_10m": 112, "wind_gusts_10m": 18.3, "uv_index": 1.4, "is_day": 1
      },
      "hourly": {
        "time": ["2027-01-01T06:00","2027-01-01T07:00","2027-01-01T08:00"],
        "temperature_2m": [10.1, 12.4, 14.0],
        "precipitation_probability": [5, 10, 20],
        "precipitation": [0.0, 0.0, 0.2],
        "weather_code": [1, 2, 2]
      },
      "daily": {
        "time": ["2027-01-01","2027-01-02"],
        "weather_code": [2, 63],
        "temperature_2m_max": [19.2, 17.4],
        "temperature_2m_min": [8.1, 9.5],
        "precipitation_probability_max": [10, 78],
        "precipitation_sum": [0.0, 12.6],
        "sunrise": ["2027-01-01T07:12","2027-01-02T07:13"],
        "sunset": ["2027-01-01T17:35","2027-01-02T17:36"],
        "uv_index_max": [3.2, 2.4],
        "wind_speed_10m_max": [14.0, 22.5]
      }
    }
    """.trimIndent()

    @Test
    fun parsesCurrentHourlyDailySafely() {
        val (current, hourly, daily) = WeatherApiService.parseForecast(forecastJson)
        assertNotNull(current)
        assertEquals(12.4, current!!.temperatureC, 0.01)
        assertEquals(10.8, current.feelsLikeC, 0.01)
        assertEquals(68, current.humidity)
        assertEquals("Partly cloudy", current.condition)
        assertEquals(1.4, current.uvIndex, 0.01)
        assertEquals(1013.2, current.pressureHpa, 0.01)
        // Hourly starts at current hour 07:00, not 06:00.
        assertEquals(2, hourly.size)
        assertEquals("2027-01-01T07:00", hourly.first().time)
        assertEquals(12.4, hourly.first().temperatureC, 0.01)
        assertEquals(2, daily.size)
        assertEquals(78, daily[1].precipitationProbability)
        assertEquals(12.6, daily[1].precipitationSumMm, 0.01)
        assertEquals("Baarish", daily[1].condition)
    }

    @Test
    fun parsesMissingForecastFieldsWithoutCrashing() {
        val (current, hourly, daily) = WeatherApiService.parseForecast("""{"current":{},"hourly":{},"daily":{}}""")
        assertEquals(null, current)
        assertTrue(hourly.isEmpty())
        assertTrue(daily.isEmpty())
    }

    @Test
    fun parsesAirQuality() {
        val aqi = WeatherApiService.parseAirQuality(
            """{"current":{"time":"2027-01-01T07:00","us_aqi":162,"pm2_5":54.2,"pm10":98.4}}"""
        )
        assertNotNull(aqi)
        assertEquals(162, aqi!!.usAqi)
        assertEquals("Unhealthy", aqi.category)
        assertEquals(54.2, aqi.pm25!!, 0.01)
    }

    @Test
    fun geocodingPrefersIndianCities() {
        val json = """{"results":[
          {"name":"Delhi","latitude":28.65,"longitude":77.23,"country":"India","admin1":"Delhi"},
          {"name":"Delhi","latitude":42.27,"longitude":-74.91,"country":"United States","admin1":"New York"}
        ]}"""
        val cities = WeatherApiService.parseGeocoding(json)
        assertEquals(2, cities.size)
        assertEquals("India", cities.first().country)
    }

    @Test
    fun parsesOfficialImdDistrictWarnings() {
        val wfs = """{"type":"FeatureCollection","features":[
          {"properties":{"District":"NEW DELHI","state":"DELHI","Date":"2027-01-01","updated_at":"2027-01-01T06:00Z",
            "Day_1":"2,4","Day1_text":"Heavy rain likely in isolated pockets","Day_2":"1","Day2_text":""}},
          {"properties":{"District":"MUMBAI","state":"MAHARASHTRA","Date":"2027-01-01",
            "Day_1":"1","Day1_text":""}}
        ]}"""
        val delhi = WeatherLocation("Delhi", state = "Delhi", latitude = 28.61, longitude = 77.21)
        val alerts = WeatherApiService.parseImdAlerts(wfs, delhi)
        assertEquals(1, alerts.size)
        assertEquals(1, alerts.first().day)
        assertTrue(alerts.first().labels.contains("Heavy Rain"))
        assertTrue(alerts.first().labels.contains("Thunderstorm & Lightning"))
        assertEquals("IMD (mausam.imd.gov.in)", alerts.first().source)
    }

    @Test
    fun cacheRoundTripPreservesData() {
        val bundle = WeatherBundle(
            location = WeatherLocation("Delhi", state = "Delhi", latitude = 28.61, longitude = 77.21),
            current = CurrentWeather("2027-01-01T07:15", 12.4, 10.8, 68, 0.0, 2, "Partly cloudy",
                9.6, 112, 18.3, 1.4, 38, 1013.2, true),
            hourly = listOf(HourlyWeather("2027-01-01T07:00", 12.4, 10, 0.0, 2, "Partly cloudy")),
            daily = listOf(DailyWeather("2027-01-01", 19.2, 8.1, 10, 0.0, 2, "Partly cloudy", "07:12", "17:35", 3.2, 14.0)),
            airQuality = AirQuality("2027-01-01T07:00", 162, 54.2, 98.4, null, null, null, null),
            alerts = emptyList(),
            fetchedAtEpochMs = 1_700_000_000_000L,
        )
        val restored = WeatherRepository.deserialize(WeatherRepository.serialize(bundle))
        assertEquals("Delhi", restored.location.name)
        assertEquals(12.4, restored.current!!.temperatureC, 0.01)
        assertEquals(162, restored.airQuality!!.usAqi)
        assertEquals(1, restored.daily.size)
        assertTrue(restored.sourceAttribution.contains("Open-Meteo"))
        assertTrue(restored.sourceAttribution.contains("IMD"))
        assertFalse(restored.timezone != "Asia/Kolkata")
    }

    @Test
    fun extractsCityFromHindiHinglishQueries() {
        assertEquals("Delhi", WeatherVoice.extractCityName("Delhi ka weather batao"))
        assertEquals("Pune", WeatherVoice.extractCityName("kal Pune mein baarish hogi kya"))
        assertEquals("Jaipur", WeatherVoice.extractCityName("weather in Jaipur"))
        assertEquals("Gajraula", WeatherVoice.extractCityName("mujhe Gajraula ka mausam batao"))
        assertEquals(null, WeatherVoice.extractCityName("mausam kaa haal batao"))
        assertEquals(null, WeatherVoice.extractCityName("yahan ka temperature kya hai"))
    }
}
