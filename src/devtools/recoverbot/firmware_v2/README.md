# RecoverBot Firmware V2

This project contains the firmware for the RecoverBot controller, targeting the
M5Stack CoreS3 device. It is the V1 firmware (`../firmware`) extended to drive
V2 racks, where every phone has its own unit board with 3 servos on the Port A
I2C cable instead of a share of a PCA9685 servo board. The host talks to it with
the same serial commands as to V1.

## V1 and V2 racks

At start-up the controller looks for unit boards at I2C addresses 10 to 25 on
Port A. It only reads while it looks.

-   **V2 rack**: every unit board found appears to the host as one board: `0x40`
    for the unit at address 10, up to `0x4F` for the unit at address 25, each
    with channels 0 to 2. The Port A 5 V output stays off.
    -   A unit board that times its own presses keeps its press and release
        positions in its own flash, and releases a servo by itself when the
        press time is up, also if the controller restarts in the meantime.
        `cal_set` and `cal_reset` save on that board. A press longer than the
        board's own hold limit is cut to that limit, and the `OK,PRESS` reply
        shows the time that was accepted.
    -   For any other unit board the controller times the press and keeps the
        calibration, as it does for a PCA9685 board.
-   **V1 rack**: if no unit board answers, the controller turns the Port A 5 V
    output on and drives PCA9685 boards at `0x40` to `0x47`, as V1 does.

A controller that has found unit boards once remembers that it belongs to a V2
rack. If the unit boards do not answer at a later start, for example because
they have no power yet, it reports an error instead of turning the 5 V output
on. `cfg_reset` clears this.

## Building the Project

The project uses PlatformIO for building. A helper script `build.sh` is
provided.

To build the firmware:

```bash
./build.sh
```

To clean build artifacts:

```bash
./build.sh -t clean
```

Note: To fully clean dependencies and force redownload, you can remove the
`.pio` directory:

```bash
rm -rf .pio
```

## Usage

The firmware communicates over Serial (baud rate 115200). It accepts text
commands.

On Linux, you can configure the serial port using `stty`. For example:

```bash
stty -F /dev/ttyACM0 115200 raw -echo -echoe -echok
```

### Supported Commands

-   `ping`: Check if device is responsive.
-   `status`: Print current status, including detected boards and active servos.
-   `help`: Print help message with supported commands.
-   `press_ms <boardHex> <ch> <ms>`: Press a servo on a specific channel for a
    duration in milliseconds.
-   `press <boardHex> <ch>`: Press a servo (auto-release at 100s cap).
-   `release <boardHex> <ch>`: Release a servo.
-   `cal_set <boardHex> <ch> <pressTick> <releaseTick>`: Set calibration for a
    servo.
-   `cal_get <boardHex> <ch>`: Get calibration for a servo.
-   `cal_reset <boardHex> <ch>`: Reset calibration for a servo.
-   `cal_list`: List all calibrations.
-   `raw on [sec] | raw off`: Enable/disable raw mode (direct tick control).
-   `raw_tick <boardHex> <ch> <tick>`: Set raw tick for a servo (requires raw
    mode ON).
-   `cfg_set <win|min|max> <val>`: Set configuration values.
-   `cfg_get`: Get current configuration.
-   `cfg_reset`: Reset configuration to defaults.
-   `units`: V2 rack only. Print what every unit board reports: whether it times
    its own presses, the pulse width of each servo in microseconds, and the time
    left of each press.

## Idle Screen

After 30 s with no serial or servo activity, the display dims the backlight and
loops a pre-generated dark-background V2 recovery animation embedded in
`src/logo.cpp` and `src/logo.h` (32-frame dirty-rect JPEG patches, resting 2 s
between loops; `logo_240.png` and `recoverbot_icon.png` hold the matching static
V2 previews). Tapping the screen or receiving any serial command restores the
log view and brightness.
