#include "esp_camera.h"
#include <WiFi.h>
#include <WebServer.h>

// =====================================================
// WIFI
// =====================================================

const char* WIFI_SSID = "shah";
const char* WIFI_PASSWORD = "12345678";

// =====================================================
// AI-THINKER ESP32-CAM PIN CONFIGURATION
// =====================================================

#define PWDN_GPIO_NUM     32
#define RESET_GPIO_NUM    -1
#define XCLK_GPIO_NUM      0
#define SIOD_GPIO_NUM     26
#define SIOC_GPIO_NUM     27

#define Y9_GPIO_NUM       35
#define Y8_GPIO_NUM       34
#define Y7_GPIO_NUM       39
#define Y6_GPIO_NUM       36
#define Y5_GPIO_NUM       21
#define Y4_GPIO_NUM       19
#define Y3_GPIO_NUM       18
#define Y2_GPIO_NUM        5

#define VSYNC_GPIO_NUM    25
#define HREF_GPIO_NUM     23
#define PCLK_GPIO_NUM     22

// =====================================================

WebServer server(80);

// =====================================================
// CAMERA STREAM
// =====================================================

void handleStream() {

  WiFiClient client = server.client();

  client.println("HTTP/1.1 200 OK");
  client.println("Content-Type: multipart/x-mixed-replace; boundary=frame");
  client.println("Cache-Control: no-cache");
  client.println("Pragma: no-cache");
  client.println("Connection: close");
  client.println();

  while (client.connected()) {

    camera_fb_t *fb = esp_camera_fb_get();

    if (!fb) {
      Serial.println("Camera capture failed");
      break;
    }

    client.printf(
      "--frame\r\n"
      "Content-Type: image/jpeg\r\n"
      "Content-Length: %u\r\n\r\n",
      fb->len
    );

    client.write(fb->buf, fb->len);
    client.print("\r\n");

    esp_camera_fb_return(fb);

    // Small delay prevents CPU/WiFi overload
    delay(1);
  }
}

// =====================================================
// SIMPLE WEB PAGE
// =====================================================

void handleRoot() {

  String html = R"rawliteral(
<!DOCTYPE html>
<html>
<head>
<meta name="viewport" content="width=device-width,initial-scale=1">

<title>ESP32-CAM Live</title>

<style>

* {
  box-sizing: border-box;
}

body {
  margin: 0;
  background: #111;
  color: white;
  font-family: Arial, sans-serif;
  text-align: center;
}

.header {
  padding: 12px;
  background: #1b1b1b;
  font-size: 20px;
  font-weight: bold;
}

.container {
  width: 100%;
  max-width: 900px;
  margin: auto;
  padding: 10px;
}

img {
  width: 100%;
  height: auto;
  display: block;
  background: black;
  border-radius: 8px;
}

.status {
  margin-top: 10px;
  color: #00ff88;
  font-size: 14px;
}

</style>

</head>

<body>

<div class="header">
  ESP32-CAM LIVE
</div>

<div class="container">

<img src="/stream">

<div class="status">
  ● LIVE
</div>

</div>

</body>
</html>
)rawliteral";

  server.send(200, "text/html", html);
}

// =====================================================
// START SERVER
// =====================================================

void startServer() {

  server.on("/", HTTP_GET, handleRoot);

  server.on("/stream", HTTP_GET, handleStream);

  server.begin();

  Serial.println("Web server started");
}

// =====================================================
// SETUP
// =====================================================

void setup() {

  Serial.begin(115200);
  Serial.setDebugOutput(false);

  Serial.println();
  Serial.println("==============================");
  Serial.println("AI-THINKER ESP32-CAM");
  Serial.println("SMOOTH LIVE STREAM");
  Serial.println("==============================");

  // ---------------------------------------------------
  // CAMERA CONFIG
  // ---------------------------------------------------

  camera_config_t config;

  config.ledc_channel = LEDC_CHANNEL_0;
  config.ledc_timer   = LEDC_TIMER_0;

  config.pin_d0 = Y2_GPIO_NUM;
  config.pin_d1 = Y3_GPIO_NUM;
  config.pin_d2 = Y4_GPIO_NUM;
  config.pin_d3 = Y5_GPIO_NUM;
  config.pin_d4 = Y6_GPIO_NUM;
  config.pin_d5 = Y7_GPIO_NUM;
  config.pin_d6 = Y8_GPIO_NUM;
  config.pin_d7 = Y9_GPIO_NUM;

  config.pin_xclk = XCLK_GPIO_NUM;
  config.pin_pclk = PCLK_GPIO_NUM;
  config.pin_vsync = VSYNC_GPIO_NUM;
  config.pin_href = HREF_GPIO_NUM;

  config.pin_sscb_sda = SIOD_GPIO_NUM;
  config.pin_sscb_scl = SIOC_GPIO_NUM;

  config.pin_pwdn = PWDN_GPIO_NUM;
  config.pin_reset = RESET_GPIO_NUM;

  config.xclk_freq_hz = 20000000;

  config.pixel_format = PIXFORMAT_JPEG;

  // ---------------------------------------------------
  // PSRAM = HIGH PERFORMANCE
  // ---------------------------------------------------

  if (psramFound()) {

    Serial.println("PSRAM: FOUND");

    // QVGA = best smoothness
    config.frame_size = FRAMESIZE_QVGA;

    // Lower number = better quality / larger JPEG
    // 12 is a good balance for streaming
    config.jpeg_quality = 12;

    // Double buffering
    config.fb_count = 2;

    // Keep newest frame
    config.grab_mode = CAMERA_GRAB_LATEST;

  } else {

    Serial.println("PSRAM: NOT FOUND");

    config.frame_size = FRAMESIZE_QQVGA;
    config.jpeg_quality = 14;
    config.fb_count = 1;
    config.grab_mode = CAMERA_GRAB_WHEN_EMPTY;
  }

  // ---------------------------------------------------
  // INIT CAMERA
  // ---------------------------------------------------

  esp_err_t err = esp_camera_init(&config);

  if (err != ESP_OK) {

    Serial.printf(
      "Camera initialization failed: 0x%x\n",
      err
    );

    while (true) {
      delay(1000);
    }
  }

  Serial.println("Camera initialized");

  // ---------------------------------------------------
  // SENSOR SETTINGS
  // ---------------------------------------------------

  sensor_t *s = esp_camera_sensor_get();

  if (s != NULL) {

    // Keep image size suitable for live streaming
    s->set_framesize(s, FRAMESIZE_QVGA);

    // Image tuning
    s->set_brightness(s, 0);
    s->set_contrast(s, 0);
    s->set_saturation(s, 0);

    // Disable unnecessary special effects
    s->set_special_effect(s, 0);

    // Auto exposure
    s->set_exposure_ctrl(s, 1);

    // Auto gain
    s->set_gain_ctrl(s, 1);

    // Auto white balance
    s->set_whitebal(s, 1);

    // Lens correction
    s->set_lenc(s, 1);
  }

  // ---------------------------------------------------
  // WIFI
  // ---------------------------------------------------

  WiFi.mode(WIFI_STA);

  WiFi.setSleep(false);

  WiFi.begin(WIFI_SSID, WIFI_PASSWORD);

  Serial.print("Connecting to WiFi");

  while (WiFi.status() != WL_CONNECTED) {

    delay(300);
    Serial.print(".");
  }

  Serial.println();
  Serial.println("WiFi connected");

  Serial.print("IP Address: ");
  Serial.println(WiFi.localIP());

  // ---------------------------------------------------
  // SERVER
  // ---------------------------------------------------

  startServer();

  Serial.println();
  Serial.println("==============================");
  Serial.println("STREAM READY");
  Serial.print("Open: http://");
  Serial.println(WiFi.localIP());
  Serial.println("==============================");
}

// =====================================================
// LOOP
// =====================================================

void loop() {

  server.handleClient();

  delay(1);
}
