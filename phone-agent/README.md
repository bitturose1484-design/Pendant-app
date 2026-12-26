# Phone Agent

This folder describes the agent layer used by the Android app in `../app`.

## Goal

Phone AI is a visible, user-controlled helper for its owner's Android phone. It can understand the current foreground screen through Android Accessibility, then carry out an approved, limited task such as opening an app, reading a screen, tapping a named control, typing into the focused field, scrolling, or opening a system page.

## Safety boundary

Android does not give ordinary apps unrestricted control of a phone. The agent therefore:

- uses only system-granted Accessibility and optional MediaProjection permissions;
- shows a persistent notification while assistance or screen capture is active;
- requires confirmation before actions that could change another app or leave the device;
- never bypasses a lock screen, PIN, biometrics, banking protections, or DRM;
- never records passwords or runs hidden screen capture;
- keeps screen data on-device unless the owner deliberately enables a cloud planner.

## Runtime flow

```text
Voice or typed request
        |
        v
Local parser / optional planner
        |
        v
Action preview and confirmation (when needed)
        |
        v
Accessibility or Android Intent skill
        |
        v
Visible result in chat
```

## Screen understanding

Accessibility is the primary screen reader: it reads text and controls exposed by the foreground app. Optional MediaProjection is a separate, owner-approved screen-capture session. Some apps deliberately hide their contents from accessibility or capture, and Phone AI respects that protection.
