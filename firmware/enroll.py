"""
Taskoura BioLock - Biometric Enrollment Routine

Diagnostic improvements:
- Explicitly verifies the R307 handshake before enrollment.
- Distinguishes NO_FINGER timeouts from UART/protocol/image errors.
- Requires a real finger-release event between the two captures.
- Exposes `last_reason` so the device client can report the failure to the backend.
- Fingerprint templates remain inside the R307 sensor; they are never transmitted.
"""

import time
import fingerprint
import led

# Human-readable reason for the most recent enrollment result.
# This is diagnostic text only; no fingerprint image/template is stored here.
last_reason = None


def _code_name(code):
    names = {
        fingerprint.CONFIRM_OK: "OK",
        fingerprint.CONFIRM_PACKET_ERR: "PACKET_ERROR",
        fingerprint.CONFIRM_NO_FINGER: "NO_FINGER",
        fingerprint.CONFIRM_FAIL_ENROLL: "ENROLLMENT_FAILURE",
        fingerprint.CONFIRM_DISORDERLY_IMG: "IMAGE_TOO_NOISY_OR_DISORDERLY",
        fingerprint.CONFIRM_TOO_SMALL_IMG: "IMAGE_TOO_SMALL",
        fingerprint.CONFIRM_NO_MATCH: "NO_MATCH",
        fingerprint.CONFIRM_FAIL_COMBINE: "TEMPLATE_COMBINE_FAILURE",
        fingerprint.CONFIRM_BAD_SLOT: "INVALID_TEMPLATE_SLOT",
        fingerprint.CONFIRM_FAIL_DELETE: "TEMPLATE_DELETE_FAILURE",
        fingerprint.CONFIRM_FAIL_CLEAR: "DATABASE_CLEAR_FAILURE",
        fingerprint.CONFIRM_FLASH_ERR: "SENSOR_FLASH_WRITE_ERROR",
        fingerprint.CONFIRM_TIMEOUT: "SENSOR_TIMEOUT",
        fingerprint.CONFIRM_COMM_ERR: "UART_OR_PACKET_COMMUNICATION_ERROR",
    }
    return names.get(code, "UNKNOWN_SENSOR_CODE")


def _wait_for_finger(timeout_sec=20, stage="first"):
    """Wait for CMD_GEN_IMG to return OK; report the last sensor code on timeout."""
    start = time.time()
    last_code = None
    communication_errors = 0

    while time.time() - start < timeout_sec:
        code = fingerprint.read_image()
        last_code = code

        if code == fingerprint.CONFIRM_OK:
            print("[BioLock] %s finger image captured." % stage.capitalize())
            return True, code

        if code == fingerprint.CONFIRM_NO_FINGER:
            # This is the normal response while the sensor surface is empty.
            communication_errors = 0
        else:
            print(
                "[BioLock] %s scan sensor response: %s (0x%02X)" %
                (stage.capitalize(), _code_name(code), code)
            )
            if code in (fingerprint.CONFIRM_COMM_ERR, fingerprint.CONFIRM_PACKET_ERR):
                communication_errors += 1
                if communication_errors >= 3:
                    return False, code
            else:
                # An image/protocol error is not the same as an empty sensor.
                return False, code

        time.sleep(0.1)

    if last_code is None:
        print("[BioLock] %s scan timed out without a sensor response." % stage.capitalize())
    else:
        print(
            "[BioLock] %s scan timed out; last response: %s (0x%02X)." %
            (stage.capitalize(), _code_name(last_code), last_code)
        )
    return False, last_code


def _wait_for_finger_release(timeout_sec=10):
    """Wait until CMD_GEN_IMG reports NO_FINGER; false means finger stayed on sensor."""
    start = time.time()
    while time.time() - start < timeout_sec:
        code = fingerprint.read_image()
        if code == fingerprint.CONFIRM_NO_FINGER:
            print("[BioLock] Finger removal detected.")
            return True
        if code not in (fingerprint.CONFIRM_OK, fingerprint.CONFIRM_COMM_ERR):
            print(
                "[BioLock] While waiting for finger removal: %s (0x%02X)" %
                (_code_name(code), code)
            )
        time.sleep(0.1)

    print("[BioLock] Finger was not removed before the release timeout.")
    return False


def _find_free_slot():
    """Scans for the lowest unused slot (1-299) in sensor library."""
    for s in range(1, 300):
        # The R307 search command checks whether the current buffer matches
        # an existing template; it does not query whether an arbitrary slot is
        # empty. The template count is used below as the existing strategy.
        fingerprint.search_finger(1, start_slot=s, count=1)

    code, count = fingerprint.template_count()
    if code == fingerprint.CONFIRM_OK:
        return count + 1 if count < 299 else 1
    return 1


def enroll(target_slot=None, timeout_sec=40):
    """
    Execute the two-touch enrollment flow.
    Returns (outcome, slot), where outcome is ENROLLED, DUPLICATE, FAILED or TIMEOUT.
    `last_reason` contains a diagnostic reason suitable for the backend response.
    """
    global last_reason
    last_reason = None

    print("[BioLock] Starting enrollment. Initializing R307 sensor...")
    led.led_blink(1, 200)

    if not fingerprint.init_sensor():
        last_reason = "SENSOR_INIT_FAILED: R307 password handshake did not succeed"
        print("[BioLock] " + last_reason)
        led.led_blink(3, 100)
        return "FAILED", None

    print("[BioLock] Sensor handshake OK. Place finger on sensor (1/2)...")
    detected, last_code = _wait_for_finger(timeout_sec // 2, "first")
    if not detected:
        if last_code == fingerprint.CONFIRM_NO_FINGER:
            last_reason = "FIRST_SCAN_TIMEOUT: R307 kept returning NO_FINGER (0x02); no image was captured"
            outcome = "TIMEOUT"
        elif last_code is None:
            last_reason = "FIRST_SCAN_NO_SENSOR_RESPONSE"
            outcome = "FAILED"
        else:
            last_reason = "FIRST_SCAN_SENSOR_ERROR: %s (0x%02X)" % (_code_name(last_code), last_code)
            outcome = "FAILED"
        print("[BioLock] " + last_reason)
        led.led_blink(3, 50)
        return outcome, None

    code = fingerprint.image_to_template(1)
    if code != fingerprint.CONFIRM_OK:
        last_reason = "FIRST_IMAGE_TO_TEMPLATE_FAILED: %s (0x%02X)" % (_code_name(code), code)
        print("[BioLock] " + last_reason)
        led.led_blink(3, 50)
        return "FAILED", None

    led.led_on()
    print("[BioLock] First image converted. Remove finger completely...")
    if not _wait_for_finger_release(8):
        last_reason = "FINGER_RELEASE_TIMEOUT: remove the finger fully before the second scan"
        print("[BioLock] " + last_reason)
        led.led_blink(3, 50)
        return "TIMEOUT", None
    led.led_off()

    time.sleep(0.5)
    print("[BioLock] Place the SAME finger again (2/2)...")
    led.led_blink(2, 100)

    detected, last_code = _wait_for_finger(timeout_sec // 2, "second")
    if not detected:
        if last_code == fingerprint.CONFIRM_NO_FINGER:
            last_reason = "SECOND_SCAN_TIMEOUT: R307 kept returning NO_FINGER (0x02); no second image was captured"
            outcome = "TIMEOUT"
        elif last_code is None:
            last_reason = "SECOND_SCAN_NO_SENSOR_RESPONSE"
            outcome = "FAILED"
        else:
            last_reason = "SECOND_SCAN_SENSOR_ERROR: %s (0x%02X)" % (_code_name(last_code), last_code)
            outcome = "FAILED"
        print("[BioLock] " + last_reason)
        led.led_blink(3, 50)
        return outcome, None

    code = fingerprint.image_to_template(2)
    if code != fingerprint.CONFIRM_OK:
        last_reason = "SECOND_IMAGE_TO_TEMPLATE_FAILED: %s (0x%02X)" % (_code_name(code), code)
        print("[BioLock] " + last_reason)
        led.led_blink(3, 50)
        return "FAILED", None

    code = fingerprint.create_model()
    if code != fingerprint.CONFIRM_OK:
        last_reason = "TEMPLATE_COMBINE_FAILED: %s (0x%02X)" % (_code_name(code), code)
        print("[BioLock] " + last_reason)
        led.led_blink(3, 50)
        return "FAILED", None

    search_code, existing_slot, score = fingerprint.search_finger(1, start_slot=0, count=300)
    if search_code == fingerprint.CONFIRM_OK and existing_slot is not None:
        last_reason = "DUPLICATE_FINGERPRINT: existing sensor slot %d" % existing_slot
        print("[BioLock] " + last_reason + " (score %d)" % score)
        led.led_blink(4, 100)
        return "DUPLICATE", existing_slot

    slot_to_use = target_slot if target_slot is not None else _find_free_slot()
    store_code = fingerprint.store_model(slot_to_use, 1)
    if store_code != fingerprint.CONFIRM_OK:
        last_reason = "STORE_TEMPLATE_FAILED: %s (0x%02X) at slot %d" % (
            _code_name(store_code), store_code, slot_to_use
        )
        print("[BioLock] " + last_reason)
        led.led_blink(3, 50)
        return "FAILED", None

    last_reason = None
    print("[BioLock] Fingerprint successfully enrolled into slot %d!" % slot_to_use)
    led.led_blink(2, 300)
    return "ENROLLED", slot_to_use


def delete_slot(slot):
    """Delete a template from the sensor flash library."""
    global last_reason
    last_reason = None

    if slot is None:
        last_reason = "DELETE_FAILED: slot is missing"
        return "FAILED", None

    print("[BioLock] Deleting template from slot %d..." % slot)
    code = fingerprint.delete_template(slot, 1)
    if code == fingerprint.CONFIRM_OK:
        print("[BioLock] Template deleted from slot %d." % slot)
        led.led_blink(1, 200)
        return "DELETED", slot

    last_reason = "DELETE_TEMPLATE_FAILED: %s (0x%02X)" % (_code_name(code), code)
    print("[BioLock] " + last_reason)
    led.led_blink(3, 50)
    return "FAILED", slot
