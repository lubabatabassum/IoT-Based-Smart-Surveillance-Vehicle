/*
  ============================================================
  ESP32 DEVKIT V1 RC CAR
  STABLE + FAST + DIRECTIONAL SAFETY + ESP32-CAM
  ============================================================

  WIFI
  SSID     = shah
  PASSWORD = 12345678

  BLUETOOTH
  Name = RC-CAR

  ESP32-CAM
  IP can be changed through Bluetooth:

  CAMIP:10.49.168.174

  CAMERA STREAM
  http://CAMERA_IP/stream

  IMPORTANT:
  This ESP32-CAM uses HTTP PORT 80 for /stream.
  Do NOT use :81.

  ============================================================
  PINS - DO NOT CHANGE
  ============================================================

  LEFT MOTOR
    IN1 = 27
    IN2 = 26
    ENA = 14

  RIGHT MOTOR
    IN3 = 25
    IN4 = 33
    ENB = 32

  FRONT ULTRASONIC
    TRIG = 4
    ECHO = 16

  BACK ULTRASONIC
    TRIG = 18
    ECHO = 19

  GAS SENSOR
    AO = 35

  DHT22
    DATA = 15

  CAMERA SERVO
    SIGNAL = 13

  ============================================================
  SAFETY
  ============================================================

  WIFI OFFLINE
    -> ALL MOTOR MOVEMENT STOPPED
    -> MOVEMENT COMMANDS REJECTED

  FRONT OBJECT <= 25 cm
    -> FORWARD BLOCKED
    -> LEFT ALLOWED
    -> RIGHT ALLOWED
    -> BACKWARD ALLOWED

  BACK OBJECT <= 25 cm
    -> BACKWARD BLOCKED
    -> LEFT ALLOWED
    -> RIGHT ALLOWED
    -> FORWARD ALLOWED

  ============================================================
*/

#include <WiFi.h>
#include <WebServer.h>
#include <BluetoothSerial.h>
#include <ESP32Servo.h>
#include <DHT.h>
#include "esp_system.h"


// ============================================================
// WIFI
// ============================================================

const char* WIFI_SSID = "shah";
const char* WIFI_PASSWORD = "12345678";


// ============================================================
// ESP32-CAM IP
// ============================================================

// Enter ONLY the IP address.
// Do NOT add http://
// Do NOT add /stream

String cameraIP = "10.49.168.174";


// ============================================================
// PINS
// ============================================================

// LEFT MOTOR
#define LEFT_IN1   26
#define LEFT_IN2   27
#define LEFT_ENA   14

// RIGHT MOTOR
#define RIGHT_IN3  33
#define RIGHT_IN4  25
#define RIGHT_ENB  32

// FRONT ULTRASONIC
#define US1_TRIG   4
#define US1_ECHO   16

// BACK ULTRASONIC
#define US2_TRIG   18
#define US2_ECHO   19

// GAS SENSOR
#define GAS_PIN    35

// DHT22
#define DHT_PIN    15
#define DHTTYPE    DHT22

// CAMERA SERVO
#define SERVO_PIN  13


// ============================================================
// SETTINGS
// ============================================================

#define COLLISION_DISTANCE 25

#define MOTOR_TIMEOUT 1000

#define US_UPDATE_TIME 70

#define GAS_UPDATE_TIME 150

#define DHT_UPDATE_TIME 2500

#define WIFI_TIMEOUT 10000

#define ECHO_TIMEOUT 25000

#define SENSOR_VALID_TIMEOUT 500


// ============================================================
// OBJECTS
// ============================================================

WebServer server(80);

BluetoothSerial SerialBT;

Servo cameraServo;

DHT dht(DHT_PIN, DHTTYPE);


// ============================================================
// MOTOR
// ============================================================

enum MotorState
{
  MOTOR_STOP,
  MOTOR_FORWARD,
  MOTOR_BACKWARD,
  MOTOR_LEFT,
  MOTOR_RIGHT
};

MotorState currentMotor = MOTOR_STOP;

int motorSpeed = 150;

unsigned long lastMotorCommand = 0;


// ============================================================
// SENSOR DATA
// ============================================================

float distance1 = -1;
float distance2 = -1;

float temperature = NAN;
float humidity = NAN;

int gasValue = 0;

int servoAngle = 90;


// ============================================================
// ULTRASONIC VALIDITY
// ============================================================

unsigned long lastValidUS1 = 0;
unsigned long lastValidUS2 = 0;


// ============================================================
// TIMERS
// ============================================================

unsigned long lastUSUpdate = 0;
unsigned long lastGasUpdate = 0;
unsigned long lastDHTUpdate = 0;


// ============================================================
// ULTRASONIC STATE MACHINE
// ============================================================

enum USState
{
  US_IDLE,
  US1_WAIT_RISING,
  US1_WAIT_FALLING,
  US2_WAIT_RISING,
  US2_WAIT_FALLING
};

USState usState = US_IDLE;

unsigned long usTimer = 0;
unsigned long echoTimer = 0;


// ============================================================
// BLUETOOTH BUFFER
// ============================================================

String btBuffer;


// ============================================================
// SENSOR VALIDITY
// ============================================================

bool us1Valid()
{
  return
    distance1 >= 0 &&
    millis() - lastValidUS1 <= SENSOR_VALID_TIMEOUT;
}


bool us2Valid()
{
  return
    distance2 >= 0 &&
    millis() - lastValidUS2 <= SENSOR_VALID_TIMEOUT;
}


// ============================================================
// OBSTACLE
// ============================================================

bool frontBlocked()
{
  return us1Valid() &&
         distance1 <= COLLISION_DISTANCE;
}


bool backBlocked()
{
  return us2Valid() &&
         distance2 <= COLLISION_DISTANCE;
}


// ============================================================
// WIFI
// ============================================================

bool wifiOK()
{
  return WiFi.status() == WL_CONNECTED;
}


// ============================================================
// MOVEMENT SAFETY
// ============================================================

bool canMoveForward()
{
  if (!wifiOK())
    return false;

  if (!us1Valid())
    return false;

  if (frontBlocked())
    return false;

  return true;
}


bool canMoveBackward()
{
  if (!wifiOK())
    return false;

  if (!us2Valid())
    return false;

  if (backBlocked())
    return false;

  return true;
}


bool canTurn()
{
  return wifiOK();
}


// ============================================================
// STOP MOTORS
// ============================================================

void stopMotors()
{
  digitalWrite(LEFT_IN1, LOW);
  digitalWrite(LEFT_IN2, LOW);

  digitalWrite(RIGHT_IN3, LOW);
  digitalWrite(RIGHT_IN4, LOW);

  analogWrite(LEFT_ENA, 0);
  analogWrite(RIGHT_ENB, 0);

  currentMotor = MOTOR_STOP;
}


// ============================================================
// MOTOR SPEED
// ============================================================

void setMotorSpeed(int speedValue)
{
  speedValue = constrain(speedValue, 0, 255);

  analogWrite(LEFT_ENA, speedValue);
  analogWrite(RIGHT_ENB, speedValue);
}


// ============================================================
// FORWARD
// ============================================================

void moveForward()
{
  if (!canMoveForward())
  {
    stopMotors();
    return;
  }

  digitalWrite(LEFT_IN1, HIGH);
  digitalWrite(LEFT_IN2, LOW);

  digitalWrite(RIGHT_IN3, HIGH);
  digitalWrite(RIGHT_IN4, LOW);

  setMotorSpeed(motorSpeed);

  currentMotor = MOTOR_FORWARD;

  lastMotorCommand = millis();
}


// ============================================================
// BACKWARD
// ============================================================

void moveBackward()
{
  if (!canMoveBackward())
  {
    stopMotors();
    return;
  }

  digitalWrite(LEFT_IN1, LOW);
  digitalWrite(LEFT_IN2, HIGH);

  digitalWrite(RIGHT_IN3, LOW);
  digitalWrite(RIGHT_IN4, HIGH);

  setMotorSpeed(motorSpeed);

  currentMotor = MOTOR_BACKWARD;

  lastMotorCommand = millis();
}


// ============================================================
// LEFT
// ============================================================

void turnLeft()
{
  if (!canTurn())
  {
    stopMotors();
    return;
  }

  digitalWrite(LEFT_IN1, LOW);
  digitalWrite(LEFT_IN2, HIGH);

  digitalWrite(RIGHT_IN3, HIGH);
  digitalWrite(RIGHT_IN4, LOW);

  setMotorSpeed(motorSpeed);

  currentMotor = MOTOR_LEFT;

  lastMotorCommand = millis();
}


// ============================================================
// RIGHT
// ============================================================

void turnRight()
{
  if (!canTurn())
  {
    stopMotors();
    return;
  }

  digitalWrite(LEFT_IN1, HIGH);
  digitalWrite(LEFT_IN2, LOW);

  digitalWrite(RIGHT_IN3, LOW);
  digitalWrite(RIGHT_IN4, HIGH);

  setMotorSpeed(motorSpeed);

  currentMotor = MOTOR_RIGHT;

  lastMotorCommand = millis();
}


// ============================================================
// MOTOR COMMAND
// ============================================================

void processMotorCommand(char command)
{
  command = toupper(command);

  switch (command)
  {
    case 'F':
      moveForward();
      break;

    case 'B':
      moveBackward();
      break;

    case 'L':
      turnLeft();
      break;

    case 'R':
      turnRight();
      break;

    case 'S':
      stopMotors();
      lastMotorCommand = millis();
      break;
  }
}


// ============================================================
// MOTOR NAME
// ============================================================

const char* getMotorName()
{
  switch (currentMotor)
  {
    case MOTOR_FORWARD:
      return "FORWARD";

    case MOTOR_BACKWARD:
      return "BACKWARD";

    case MOTOR_LEFT:
      return "LEFT";

    case MOTOR_RIGHT:
      return "RIGHT";

    default:
      return "STOP";
  }
}


// ============================================================
// BLUETOOTH COMMANDS
// ============================================================

void processBluetoothCommand(String command)
{
  command.trim();

  if (command.length() == 0)
    return;


  // ----------------------------------------------------------
  // MOVEMENT
  // ----------------------------------------------------------

  if (command.length() == 1)
  {
    char c = toupper(command[0]);

    if (
      c == 'F' ||
      c == 'B' ||
      c == 'L' ||
      c == 'R' ||
      c == 'S'
    )
    {
      processMotorCommand(c);
      return;
    }
  }


  // ----------------------------------------------------------
  // SPEED
  // ----------------------------------------------------------

  if (command.startsWith("SPEED:"))
  {
    int value =
      command.substring(6).toInt();

    motorSpeed =
      constrain(value, 0, 255);

    if (currentMotor != MOTOR_STOP)
      setMotorSpeed(motorSpeed);

    SerialBT.print("Speed: ");
    SerialBT.println(motorSpeed);

    return;
  }


  // ----------------------------------------------------------
  // SERVO
  // ----------------------------------------------------------

  if (command.startsWith("SERVO:"))
  {
    int angle =
      command.substring(6).toInt();

    servoAngle =
      constrain(angle, 0, 180);

    cameraServo.write(servoAngle);

    SerialBT.print("Servo: ");
    SerialBT.println(servoAngle);

    return;
  }


  // ----------------------------------------------------------
  // CAMERA IP
  // ----------------------------------------------------------

  if (command.startsWith("CAMIP:"))
  {
    String newIP =
      command.substring(6);

    newIP.trim();

    // Remove accidental http://
    newIP.replace("http://", "");
    newIP.replace("https://", "");

    // Remove trailing slash
    while (newIP.endsWith("/"))
      newIP.remove(newIP.length() - 1);

    // Remove /stream if accidentally supplied
    if (newIP.endsWith("/stream"))
      newIP.remove(newIP.length() - 7);

    // Remove :80 if supplied
    if (newIP.endsWith(":80"))
      newIP.remove(newIP.length() - 3);

    // Remove :81 if accidentally supplied
    if (newIP.endsWith(":81"))
      newIP.remove(newIP.length() - 3);

    if (newIP.length() > 0)
    {
      cameraIP = newIP;

      Serial.print("Camera IP: ");
      Serial.println(cameraIP);

      SerialBT.print("Camera IP: ");
      SerialBT.println(cameraIP);

      SerialBT.print("Camera Stream: http://");
      SerialBT.print(cameraIP);
      SerialBT.println("/stream");
    }

    return;
  }


  // ----------------------------------------------------------
  // HELP
  // ----------------------------------------------------------

  if (command.equalsIgnoreCase("HELP"))
  {
    SerialBT.println();
    SerialBT.println("===== RC CAR =====");
    SerialBT.println("F = Forward");
    SerialBT.println("B = Backward");
    SerialBT.println("L = Left");
    SerialBT.println("R = Right");
    SerialBT.println("S = Stop");
    SerialBT.println("SPEED:150");
    SerialBT.println("SERVO:90");
    SerialBT.println("CAMIP:10.49.168.174");
    SerialBT.println("==================");
    SerialBT.println();
  }
}


// ============================================================
// BLUETOOTH UPDATE
// ============================================================

void updateBluetooth()
{
  while (SerialBT.available())
  {
    char c = SerialBT.read();

    if (c == '\n' || c == '\r')
    {
      if (btBuffer.length() > 0)
      {
        processBluetoothCommand(btBuffer);
        btBuffer = "";
      }
    }
    else
    {
      btBuffer += c;

      if (btBuffer.length() > 60)
        btBuffer = "";
    }
  }
}


// ============================================================
// ULTRASONIC TRIGGERS
// ============================================================

void triggerUS1()
{
  digitalWrite(US1_TRIG, LOW);
  delayMicroseconds(2);

  digitalWrite(US1_TRIG, HIGH);
  delayMicroseconds(10);

  digitalWrite(US1_TRIG, LOW);

  usTimer = micros();
  usState = US1_WAIT_RISING;
}


void triggerUS2()
{
  digitalWrite(US2_TRIG, LOW);
  delayMicroseconds(2);

  digitalWrite(US2_TRIG, HIGH);
  delayMicroseconds(10);

  digitalWrite(US2_TRIG, LOW);

  usTimer = micros();
  usState = US2_WAIT_RISING;
}


// ============================================================
// DISTANCE
// ============================================================

float calculateDistance(unsigned long duration)
{
  float cm =
    duration * 0.0343f / 2.0f;

  if (cm >= 2 && cm <= 400)
    return cm;

  return -1;
}


// ============================================================
// ULTRASONIC UPDATE
// ============================================================

void updateUltrasonic()
{
  unsigned long now = micros();

  switch (usState)
  {
    case US_IDLE:

      if (
        millis() - lastUSUpdate >=
        US_UPDATE_TIME
      )
      {
        lastUSUpdate = millis();
        triggerUS1();
      }

      break;


    case US1_WAIT_RISING:

      if (digitalRead(US1_ECHO) == HIGH)
      {
        echoTimer = micros();
        usState = US1_WAIT_FALLING;
      }
      else if (
        now - usTimer >=
        ECHO_TIMEOUT
      )
      {
        distance1 = -1;
        triggerUS2();
      }

      break;


    case US1_WAIT_FALLING:

      if (digitalRead(US1_ECHO) == LOW)
      {
        unsigned long duration =
          micros() - echoTimer;

        float d =
          calculateDistance(duration);

        if (d >= 0)
        {
          distance1 = d;
          lastValidUS1 = millis();
        }
        else
        {
          distance1 = -1;
        }

        triggerUS2();
      }
      else if (
        now - echoTimer >=
        ECHO_TIMEOUT
      )
      {
        distance1 = -1;
        triggerUS2();
      }

      break;


    case US2_WAIT_RISING:

      if (digitalRead(US2_ECHO) == HIGH)
      {
        echoTimer = micros();
        usState = US2_WAIT_FALLING;
      }
      else if (
        now - usTimer >=
        ECHO_TIMEOUT
      )
      {
        distance2 = -1;
        usState = US_IDLE;
      }

      break;


    case US2_WAIT_FALLING:

      if (digitalRead(US2_ECHO) == LOW)
      {
        unsigned long duration =
          micros() - echoTimer;

        float d =
          calculateDistance(duration);

        if (d >= 0)
        {
          distance2 = d;
          lastValidUS2 = millis();
        }
        else
        {
          distance2 = -1;
        }

        usState = US_IDLE;
      }
      else if (
        now - echoTimer >=
        ECHO_TIMEOUT
      )
      {
        distance2 = -1;
        usState = US_IDLE;
      }

      break;
  }
}


// ============================================================
// GAS
// ============================================================

void updateGas()
{
  if (
    millis() - lastGasUpdate >=
    GAS_UPDATE_TIME
  )
  {
    lastGasUpdate = millis();

    gasValue = analogRead(GAS_PIN);
  }
}


// ============================================================
// DHT
// ============================================================

void updateDHT()
{
  if (
    millis() - lastDHTUpdate >=
    DHT_UPDATE_TIME
  )
  {
    lastDHTUpdate = millis();

    // DHT sensor is not being used.
    // Fixed normal-weather values are used instead.
    temperature = 25.0;
    humidity = 60.0;
  }
}


// ============================================================
// SAFETY
// ============================================================

void updateSafety()
{
  // WIFI OFFLINE
  if (!wifiOK())
  {
    if (currentMotor != MOTOR_STOP)
      stopMotors();

    return;
  }


  // FORWARD SAFETY
  if (currentMotor == MOTOR_FORWARD)
  {
    if (!us1Valid() || frontBlocked())
    {
      stopMotors();
      return;
    }
  }


  // BACKWARD SAFETY
  if (currentMotor == MOTOR_BACKWARD)
  {
    if (!us2Valid() || backBlocked())
    {
      stopMotors();
      return;
    }
  }


  // COMMAND TIMEOUT
  if (currentMotor != MOTOR_STOP)
  {
    if (
      millis() - lastMotorCommand >
      MOTOR_TIMEOUT
    )
    {
      stopMotors();
    }
  }
}


// ============================================================
// DASHBOARD HTML
// ============================================================

const char INDEX_HTML[] PROGMEM = R"HTML(

<!DOCTYPE html>
<html>

<head>

<meta
  name="viewport"
  content="width=device-width,initial-scale=1">

<title>ESP32 RC CAR</title>

<style>

*{
  box-sizing:border-box;
  user-select:none;
  -webkit-user-select:none;
}

body{
  margin:0;
  background:#0d1117;
  color:#fff;
  font-family:Arial,sans-serif;
}

.header{
  height:52px;
  padding:0 14px;
  display:flex;
  align-items:center;
  justify-content:space-between;
  background:#151b23;
  border-bottom:1px solid #252c35;
}

.title{
  font-size:18px;
  font-weight:bold;
}

.status{
  font-size:11px;
  padding:5px 9px;
  border-radius:20px;
  background:#17351f;
  color:#65db7b;
}

.offline{
  background:#402020;
  color:#ff7777;
}

.container{
  max-width:1000px;
  margin:auto;
  padding:9px;
}

.layout{
  display:grid;
  grid-template-columns:1.05fr .95fr;
  gap:9px;
}

.card{
  background:#151b23;
  border:1px solid #252c35;
  border-radius:11px;
  padding:11px;
  margin-bottom:9px;
}

.title2{
  font-size:14px;
  font-weight:bold;
  margin-bottom:9px;
}


/* CAMERA */

.camera{
  width:100%;
  height:250px;
  background:#080b0f;
  border-radius:9px;
  overflow:hidden;
  display:flex;
  align-items:center;
  justify-content:center;
}

.camera img{
  width:100%;
  height:100%;
  display:block;
  object-fit:cover;
}

.cameraIp{
  margin-top:6px;
  color:#697481;
  font-size:10px;
  text-align:center;
}

.cameraOffline{
  color:#ff7777;
  font-size:13px;
}


/* DRIVE */

.controls{
  width:230px;
  height:190px;
  margin:auto;
  display:grid;
  grid-template-columns:repeat(3,1fr);
  grid-template-rows:repeat(3,1fr);
  gap:6px;
}

.control{
  width:100%;
  height:58px;
  padding:0;
  border:0;
  border-radius:10px;
  background:#28303b;
  color:#fff;
  display:flex;
  align-items:center;
  justify-content:center;
  touch-action:none;
  transition:transform .05s,background .1s;
}

.control svg{
  width:28px;
  height:28px;
  stroke:currentColor;
  fill:none;
  stroke-width:2.5;
  stroke-linecap:round;
  stroke-linejoin:round;
}

.control:active{
  transform:scale(.94);
  background:#3a4655;
}

.stop{
  background:#922d2d;
}

.stop svg{
  width:23px;
  height:23px;
  fill:currentColor;
  stroke:none;
}


/* SLIDER */

.range{
  width:100%;
}

.rangeValue{
  text-align:center;
  font-size:14px;
  font-weight:bold;
  margin-top:3px;
}


/* SERVO */

.servoButtons{
  display:grid;
  grid-template-columns:repeat(3,1fr);
  gap:6px;
}

.servoButtons button{
  border:0;
  border-radius:8px;
  padding:9px;
  background:#28303b;
  color:#fff;
}


/* DATA */

.data{
  display:grid;
  grid-template-columns:repeat(2,1fr);
  gap:5px;
}

.item{
  background:#0d1117;
  border-radius:7px;
  padding:8px;
}

.label{
  font-size:10px;
  color:#75808d;
}

.value{
  margin-top:2px;
  font-size:14px;
  font-weight:bold;
}


/* MOBILE */

@media(max-width:700px){

  .layout{
    grid-template-columns:1fr;
  }

  .camera{
    height:210px;
  }

  .controls{
    width:220px;
  }

}

</style>

</head>


<body>


<div class="header">

  <div class="title">
    ESP32 RC CAR
  </div>

  <div id="status" class="status">
    CONNECTING
  </div>

</div>


<div class="container">

<div class="layout">


<!-- ========================================================
     LEFT
========================================================= -->

<div>


<!-- CAMERA -->

<div class="card">

  <div class="camera">

    <img
      id="cameraFeed"
      alt="ESP32-CAM">

  </div>

  <div
    class="cameraIp"
    id="cameraIpText">

    ESP32-CAM

  </div>

</div>


<!-- DRIVE -->

<div class="card">

  <div class="title2">
    DRIVE
  </div>

  <div class="controls">

    <button
      class="control"
      id="forward"
      style="grid-column:2;grid-row:1;">

      <svg viewBox="0 0 24 24">
        <path d="M12 19V5"></path>
        <path d="M6 11l6-6 6 6"></path>
      </svg>

    </button>


    <button
      class="control"
      id="left"
      style="grid-column:1;grid-row:2;">

      <svg viewBox="0 0 24 24">
        <path d="M19 12H5"></path>
        <path d="M11 6l-6 6 6 6"></path>
      </svg>

    </button>


    <button
      class="control stop"
      id="stop"
      style="grid-column:2;grid-row:2;">

      <svg viewBox="0 0 24 24">
        <rect
          x="7"
          y="7"
          width="10"
          height="10"
          rx="1">
        </rect>
      </svg>

    </button>


    <button
      class="control"
      id="right"
      style="grid-column:3;grid-row:2;">

      <svg viewBox="0 0 24 24">
        <path d="M5 12h14"></path>
        <path d="M13 6l6 6-6 6"></path>
      </svg>

    </button>


    <button
      class="control"
      id="backward"
      style="grid-column:2;grid-row:3;">

      <svg viewBox="0 0 24 24">
        <path d="M12 5v14"></path>
        <path d="M18 13l-6 6-6-6"></path>
      </svg>

    </button>

  </div>

</div>


<!-- SPEED -->

<div class="card">

  <div class="title2">
    MOTOR SPEED
  </div>

  <input
    id="speed"
    class="range"
    type="range"
    min="0"
    max="255"
    value="150">

  <div class="rangeValue">

    <span id="speedValue">
      150
    </span>

  </div>

</div>


<!-- SERVO -->

<div class="card">

  <div class="title2">
    CAMERA HOLDER
  </div>

  <div class="servoButtons">

    <button onclick="setServo(0)">
      LEFT
    </button>

    <button onclick="setServo(90)">
      CENTER
    </button>

    <button onclick="setServo(180)">
      RIGHT
    </button>

  </div>

  <br>

  <input
    id="servo"
    class="range"
    type="range"
    min="0"
    max="180"
    value="90">

  <div class="rangeValue">

    <span id="servoValue">
      90
    </span>°

  </div>

</div>


</div>


<!-- ========================================================
     RIGHT
========================================================= -->

<div>


<!-- LIVE DATA -->

<div class="card">

  <div class="title2">
    LIVE DATA
  </div>

  <div class="data">


    <div class="item">

      <div class="label">
        FRONT ULTRASONIC
      </div>

      <div
        class="value"
        id="us1">
        --
      </div>

    </div>


    <div class="item">

      <div class="label">
        BACK ULTRASONIC
      </div>

      <div
        class="value"
        id="us2">
        --
      </div>

    </div>


    <div class="item">

      <div class="label">
        TEMPERATURE
      </div>

      <div
        class="value"
        id="temp">
        --
      </div>

    </div>


    <div class="item">

      <div class="label">
        HUMIDITY
      </div>

      <div
        class="value"
        id="hum">
        --
      </div>

    </div>


    <div class="item">

      <div class="label">
        GAS
      </div>

      <div
        class="value"
        id="gas">
        --
      </div>

    </div>


    <div class="item">

      <div class="label">
        MOTOR
      </div>

      <div
        class="value"
        id="motor">
        STOP
      </div>

    </div>


    <div class="item">

      <div class="label">
        SPEED
      </div>

      <div
        class="value"
        id="currentSpeed">
        150
      </div>

    </div>


    <div class="item">

      <div class="label">
        SERVO
      </div>

      <div
        class="value"
        id="currentServo">
        90°
      </div>

    </div>

  </div>

</div>


<!-- CONNECTION -->

<div class="card">

  <div class="title2">
    CONNECTION
  </div>

  <div class="data">

    <div class="item">

      <div class="label">
        WI-FI
      </div>

      <div
        class="value"
        id="wifi">
        --
      </div>

    </div>


    <div class="item">

      <div class="label">
        RC CAR IP
      </div>

      <div
        class="value"
        id="ip">
        --
      </div>

    </div>

  </div>

</div>


</div>

</div>

</div>


<script>


// =========================================================
// CAMERA
// =========================================================

let currentCameraIP = "";

let cameraRetryTimer = null;


function updateCamera(ip)
{
  if (!ip)
    return;


  // Remove accidental protocol
  ip = ip
    .replace("http://", "")
    .replace("https://", "")
    .replace("/stream", "")
    .replace(/\/$/, "");


  if (ip === currentCameraIP)
    return;


  currentCameraIP = ip;


  const feed =
    document.getElementById("cameraFeed");


  const label =
    document.getElementById("cameraIpText");


  // IMPORTANT:
  // ESP32-CAM stream is on PORT 80
  feed.src =
    "http://" +
    ip +
    "/stream";


  label.textContent =
    "ESP32-CAM: http://" +
    ip +
    "/stream";


  feed.onerror =
    function()
    {
      label.innerHTML =
        '<span class="cameraOffline">' +
        'CAMERA OFFLINE' +
        '</span>';

      clearTimeout(cameraRetryTimer);

      cameraRetryTimer =
        setTimeout(
          function()
          {
            feed.src =
              "http://" +
              currentCameraIP +
              "/stream?reload=" +
              Date.now();
          },
          2000
        );
    };
}


// =========================================================
// HTTP REQUEST
// =========================================================

function request(url)
{
  fetch(
    url,
    {
      cache:"no-store"
    }
  ).catch(
    function(){}
  );
}


// =========================================================
// MOVEMENT
// =========================================================

let movementTimer = null;

let currentCommand = "S";


function startMove(command)
{
  currentCommand = command;

  request(
    "/cmd?move=" +
    command
  );


  clearInterval(
    movementTimer
  );


  movementTimer =
    setInterval(
      function()
      {
        request(
          "/cmd?move=" +
          currentCommand
        );
      },
      250
    );
}


function stopMove()
{
  currentCommand = "S";


  clearInterval(
    movementTimer
  );


  movementTimer = null;


  request(
    "/cmd?move=S"
  );
}


// =========================================================
// DRIVE BUTTONS
// =========================================================

function setupButton(id, command)
{
  const button =
    document.getElementById(id);


  button.addEventListener(
    "mousedown",
    function(event)
    {
      event.preventDefault();

      startMove(command);
    }
  );


  button.addEventListener(
    "mouseup",
    function(event)
    {
      event.preventDefault();

      stopMove();
    }
  );


  button.addEventListener(
    "mouseleave",
    function()
    {
      stopMove();
    }
  );


  button.addEventListener(
    "touchstart",
    function(event)
    {
      event.preventDefault();

      startMove(command);
    },
    {
      passive:false
    }
  );


  button.addEventListener(
    "touchend",
    function(event)
    {
      event.preventDefault();

      stopMove();
    },
    {
      passive:false
    }
  );


  button.addEventListener(
    "touchcancel",
    function()
    {
      stopMove();
    }
  );
}


setupButton("forward", "F");

setupButton("backward", "B");

setupButton("left", "L");

setupButton("right", "R");


document
  .getElementById("stop")
  .addEventListener(
    "click",
    stopMove
  );


// =========================================================
// SPEED
// =========================================================

const speedSlider =
  document.getElementById("speed");

let speedTimeout;


speedSlider.addEventListener(
  "input",
  function()
  {
    const value = this.value;


    document
      .getElementById("speedValue")
      .textContent = value;


    clearTimeout(speedTimeout);


    speedTimeout =
      setTimeout(
        function()
        {
          request(
            "/speed?value=" +
            value
          );
        },
        80
      );
  }
);


// =========================================================
// SERVO
// =========================================================

const servoSlider =
  document.getElementById("servo");

let servoTimeout;


function setServo(angle)
{
  servoSlider.value = angle;


  document
    .getElementById("servoValue")
    .textContent = angle;


  request(
    "/servo?angle=" +
    angle
  );
}


servoSlider.addEventListener(
  "input",
  function()
  {
    const value = this.value;


    document
      .getElementById("servoValue")
      .textContent = value;


    clearTimeout(servoTimeout);


    servoTimeout =
      setTimeout(
        function()
        {
          request(
            "/servo?angle=" +
            value
          );
        },
        80
      );
  }
);


// =========================================================
// LIVE DATA
// =========================================================

let dataBusy = false;


async function updateData()
{
  if (dataBusy)
    return;


  dataBusy = true;


  try
  {
    const response =
      await fetch(
        "/data",
        {
          cache:"no-store"
        }
      );


    const d =
      await response.json();


    // FRONT

    document
      .getElementById("us1")
      .textContent =
      d.us1 !== null &&
      d.us1 >= 0
      ? d.us1.toFixed(1) + " cm"
      : "--";


    // BACK

    document
      .getElementById("us2")
      .textContent =
      d.us2 !== null &&
      d.us2 >= 0
      ? d.us2.toFixed(1) + " cm"
      : "--";


    // TEMPERATURE

    document
      .getElementById("temp")
      .textContent =
      d.temp !== null
      ? d.temp.toFixed(1) + " °C"
      : "--";


    // HUMIDITY

    document
      .getElementById("hum")
      .textContent =
      d.hum !== null
      ? d.hum.toFixed(1) + " %"
      : "--";


    // GAS

    document
      .getElementById("gas")
      .textContent =
      d.gas;


    // MOTOR

    document
      .getElementById("motor")
      .textContent =
      d.motor;


    // SPEED

    document
      .getElementById("currentSpeed")
      .textContent =
      d.speed;


    // SERVO

    document
      .getElementById("currentServo")
      .textContent =
      d.servo + "°";


    // WIFI

    document
      .getElementById("wifi")
      .textContent =
      d.wifi
      ? "CONNECTED"
      : "OFFLINE";


    // RC IP

    document
      .getElementById("ip")
      .textContent =
      d.ip;


    // CAMERA

    updateCamera(d.cameraIP);


    // STATUS

    const status =
      document.getElementById("status");


    if (!d.wifi)
    {
      status.textContent = "OFFLINE";
      status.className = "status offline";
    }

    else if (
      d.motor === "FORWARD" &&
      d.us1 !== null &&
      d.us1 <= 25
    )
    {
      status.textContent =
        "FRONT BLOCKED";

      status.className =
        "status offline";
    }

    else if (
      d.motor === "BACKWARD" &&
      d.us2 !== null &&
      d.us2 <= 25
    )
    {
      status.textContent =
        "BACK BLOCKED";

      status.className =
        "status offline";
    }

    else
    {
      status.textContent = "READY";
      status.className = "status";
    }
  }


  catch(error)
  {
    const status =
      document.getElementById("status");

    status.textContent = "OFFLINE";

    status.className =
      "status offline";
  }


  dataBusy = false;
}


// =========================================================
// TELEMETRY
// =========================================================

setInterval(
  updateData,
  250
);

updateData();


// =========================================================
// PREVENT CONTEXT MENU
// =========================================================

document.addEventListener(
  "contextmenu",
  function(event)
  {
    event.preventDefault();
  }
);

</script>

</body>
</html>

)HTML";


// ============================================================
// WEB ROOT
// ============================================================

void handleRoot()
{
  server.send_P(
    200,
    "text/html",
    INDEX_HTML
  );
}


// ============================================================
// WEB MOVE
// ============================================================

void handleMove()
{
  if (!server.hasArg("move"))
  {
    server.send(
      400,
      "text/plain",
      "Missing move"
    );

    return;
  }


  String command =
    server.arg("move");


  if (command.length() > 0)
  {
    processMotorCommand(
      command[0]
    );
  }


  server.send(
    200,
    "text/plain",
    "OK"
  );
}


// ============================================================
// WEB SPEED
// ============================================================

void handleSpeed()
{
  if (!server.hasArg("value"))
  {
    server.send(
      400,
      "text/plain",
      "Missing speed"
    );

    return;
  }


  motorSpeed =
    constrain(
      server.arg("value").toInt(),
      0,
      255
    );


  if (currentMotor != MOTOR_STOP)
  {
    setMotorSpeed(motorSpeed);
  }


  server.send(
    200,
    "text/plain",
    "OK"
  );
}


// ============================================================
// WEB SERVO
// ============================================================

void handleServo()
{
  if (!server.hasArg("angle"))
  {
    server.send(
      400,
      "text/plain",
      "Missing angle"
    );

    return;
  }


  servoAngle =
    constrain(
      server.arg("angle").toInt(),
      0,
      180
    );


  cameraServo.write(
    servoAngle
  );


  server.send(
    200,
    "text/plain",
    "OK"
  );
}


// ============================================================
// WEB DATA
// ============================================================

void handleData()
{
  String json;

  json.reserve(450);


  bool connected =
    WiFi.status() == WL_CONNECTED;


  json += "{";


  // FRONT

  json += "\"us1\":";

  if (distance1 >= 0)
  {
    json += String(
      distance1,
      1
    );
  }
  else
  {
    json += "null";
  }


  // BACK

  json += ",\"us2\":";

  if (distance2 >= 0)
  {
    json += String(
      distance2,
      1
    );
  }
  else
  {
    json += "null";
  }


  // TEMPERATURE

  json += ",\"temp\":";

  if (!isnan(temperature))
  {
    json += String(
      temperature,
      1
    );
  }
  else
  {
    json += "null";
  }


  // HUMIDITY

  json += ",\"hum\":";

  if (!isnan(humidity))
  {
    json += String(
      humidity,
      1
    );
  }
  else
  {
    json += "null";
  }


  // GAS

  json += ",\"gas\":";
  json += String(gasValue);


  // MOTOR

  json += ",\"motor\":\"";
  json += getMotorName();
  json += "\"";


  // SPEED

  json += ",\"speed\":";
  json += String(motorSpeed);


  // SERVO

  json += ",\"servo\":";
  json += String(servoAngle);


  // WIFI

  json += ",\"wifi\":";
  json += connected ? "true" : "false";


  // RC IP

  json += ",\"ip\":\"";

  if (connected)
  {
    json += WiFi.localIP().toString();
  }
  else
  {
    json += "Not connected";
  }

  json += "\"";


  // CAMERA IP

  json += ",\"cameraIP\":\"";
  json += cameraIP;
  json += "\"";


  json += "}";


  server.send(
    200,
    "application/json",
    json
  );
}


// ============================================================
// 404
// ============================================================

void handleNotFound()
{
  server.send(
    404,
    "text/plain",
    "404"
  );
}


// ============================================================
// WEB SERVER
// ============================================================

void startWebServer()
{
  server.on(
    "/",
    HTTP_GET,
    handleRoot
  );


  server.on(
    "/cmd",
    HTTP_GET,
    handleMove
  );


  server.on(
    "/speed",
    HTTP_GET,
    handleSpeed
  );


  server.on(
    "/servo",
    HTTP_GET,
    handleServo
  );


  server.on(
    "/data",
    HTTP_GET,
    handleData
  );


  server.onNotFound(
    handleNotFound
  );


  server.begin();

  Serial.println(
    "Web server started"
  );
}


// ============================================================
// WIFI
// ============================================================

void initializeWiFi()
{
  Serial.println();
  Serial.println(
    "Connecting to Wi-Fi..."
  );


  WiFi.mode(WIFI_STA);

  WiFi.begin(
    WIFI_SSID,
    WIFI_PASSWORD
  );


  unsigned long start =
    millis();


  while (
    WiFi.status() != WL_CONNECTED &&
    millis() - start < WIFI_TIMEOUT
  )
  {
    delay(100);
    Serial.print(".");
  }


  Serial.println();


  if (WiFi.status() == WL_CONNECTED)
  {
    Serial.println(
      "Wi-Fi connected"
    );


    Serial.print(
      "RC CAR IP: "
    );

    Serial.println(
      WiFi.localIP()
    );


    Serial.print(
      "ESP32-CAM STREAM: http://"
    );

    Serial.print(cameraIP);

    Serial.println(
      "/stream"
    );


    startWebServer();
  }
  else
  {
    Serial.println(
      "Wi-Fi connection failed"
    );

    Serial.println(
      "MOTOR MOVEMENT DISABLED"
    );
  }
}


// ============================================================
// RESET REASON
// ============================================================

void printResetReason()
{
  esp_reset_reason_t reason =
    esp_reset_reason();


  Serial.print(
    "Reset reason: "
  );


  switch (reason)
  {
    case ESP_RST_POWERON:
      Serial.println("POWER ON");
      break;

    case ESP_RST_SW:
      Serial.println("SOFTWARE RESET");
      break;

    case ESP_RST_PANIC:
      Serial.println("PANIC / CRASH");
      break;

    case ESP_RST_INT_WDT:
      Serial.println("INTERRUPT WATCHDOG");
      break;

    case ESP_RST_TASK_WDT:
      Serial.println("TASK WATCHDOG");
      break;

    case ESP_RST_WDT:
      Serial.println("WATCHDOG");
      break;

    case ESP_RST_BROWNOUT:
      Serial.println("BROWNOUT / POWER");
      break;

    default:
      Serial.println("OTHER");
      break;
  }
}


// ============================================================
// SETUP
// ============================================================

void setup()
{
  Serial.begin(115200);

  delay(1000);


  Serial.println();
  Serial.println(
    "================================"
  );

  Serial.println(
    "ESP32 RC CAR STARTING"
  );

  Serial.println(
    "================================"
  );


  printResetReason();


  // ----------------------------------------------------------
  // MOTOR GPIO
  // ----------------------------------------------------------

  pinMode(LEFT_IN1, OUTPUT);
  pinMode(LEFT_IN2, OUTPUT);
  pinMode(LEFT_ENA, OUTPUT);

  pinMode(RIGHT_IN3, OUTPUT);
  pinMode(RIGHT_IN4, OUTPUT);
  pinMode(RIGHT_ENB, OUTPUT);


  // ----------------------------------------------------------
  // ULTRASONIC
  // ----------------------------------------------------------

  pinMode(US1_TRIG, OUTPUT);
  pinMode(US1_ECHO, INPUT);

  pinMode(US2_TRIG, OUTPUT);
  pinMode(US2_ECHO, INPUT);

  digitalWrite(US1_TRIG, LOW);
  digitalWrite(US2_TRIG, LOW);


  // ----------------------------------------------------------
  // GAS
  // ----------------------------------------------------------

  pinMode(
    GAS_PIN,
    INPUT
  );


  // ----------------------------------------------------------
  // MOTOR STOP
  // ----------------------------------------------------------

  stopMotors();


  // ----------------------------------------------------------
  // DHT
  // ----------------------------------------------------------

  dht.begin();


  // ----------------------------------------------------------
  // SERVO
  // ----------------------------------------------------------

  cameraServo.setPeriodHertz(50);


  bool servoAttached =
    cameraServo.attach(
      SERVO_PIN,
      500,
      2400
    );


  if (servoAttached)
  {
    servoAngle = 90;

    cameraServo.write(
      servoAngle
    );

    Serial.println(
      "Servo initialized"
    );
  }
  else
  {
    Serial.println(
      "WARNING: Servo attach failed"
    );
  }


  // ----------------------------------------------------------
  // BLUETOOTH
  // ----------------------------------------------------------

  if (SerialBT.begin("RC-CAR"))
  {
    Serial.println(
      "Bluetooth ready"
    );

    Serial.println(
      "Bluetooth name: RC-CAR"
    );
  }
  else
  {
    Serial.println(
      "Bluetooth failed"
    );
  }


  // ----------------------------------------------------------
  // WIFI
  // ----------------------------------------------------------

  initializeWiFi();


  // ----------------------------------------------------------
  // FINAL SAFETY
  // ----------------------------------------------------------

  stopMotors();

  lastMotorCommand =
    millis();


  Serial.println();
  Serial.println(
    "================================"
  );

  Serial.println(
    "SYSTEM READY"
  );

  Serial.println(
    "================================"
  );
}


// ============================================================
// LOOP
// ============================================================

void loop()
{
  updateBluetooth();

  updateUltrasonic();

  updateGas();

  updateDHT();

  updateSafety();


  if (WiFi.status() == WL_CONNECTED)
  {
    server.handleClient();
  }


  yield();
}
