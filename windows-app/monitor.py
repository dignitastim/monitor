"""
Class Monitor - Windows Desktop App
Tracks active window/application usage and reports to server
"""

import ctypes
import json
import os
import sys
import threading
import time
from datetime import datetime, timezone
from pathlib import Path

import requests

# Windows API for getting active window
user32 = ctypes.windll.user32
kernel32 = ctypes.windll.kernel32

# Config file path
CONFIG_FILE = Path.home() / ".classmonitor" / "config.json"

class WindowMonitor:
    def __init__(self):
        self.config = self.load_config()
        self.running = False
        self.current_window = None
        self.current_window_start = None
        self.session_id = None
        self.pending_logs = []
        self.last_heartbeat = None
        self.session_start_time = None
        self.auto_stop_minutes = 120  # Default 2 hours
        self.on_auto_stop = None  # Callback for auto-stop

    def load_config(self):
        """Load configuration from file"""
        if CONFIG_FILE.exists():
            try:
                with open(CONFIG_FILE, 'r') as f:
                    return json.load(f)
            except:
                pass
        return {}

    def save_config(self, config):
        """Save configuration to file"""
        CONFIG_FILE.parent.mkdir(parents=True, exist_ok=True)
        with open(CONFIG_FILE, 'w') as f:
            json.dump(config, f)
        self.config = config

    def get_active_window_title(self):
        """Get the title of the currently active window"""
        try:
            hwnd = user32.GetForegroundWindow()
            length = user32.GetWindowTextLengthW(hwnd)
            if length > 0:
                buff = ctypes.create_unicode_buffer(length + 1)
                user32.GetWindowTextW(hwnd, buff, length + 1)
                return buff.value
        except:
            pass
        return None

    def get_process_name(self):
        """Get the process name of the active window"""
        try:
            import psutil
            hwnd = user32.GetForegroundWindow()
            pid = ctypes.c_ulong()
            user32.GetWindowThreadProcessId(hwnd, ctypes.byref(pid))
            process = psutil.Process(pid.value)
            return process.name()
        except:
            return None

    def categorize_window(self, title, process_name=None):
        """Categorize window into app name"""
        if not title:
            return None, None

        title_lower = title.lower()
        process_lower = (process_name or "").lower()

        # Browsers - detect by process name OR title
        browsers = {
            'chrome': 'Chrome',
            'firefox': 'Firefox',
            'mozilla': 'Firefox',
            'edge': 'Edge',
            'msedge': 'Edge',
            'opera': 'Opera',
            'brave': 'Brave',
            'safari': 'Safari',
            'vivaldi': 'Vivaldi',
            'chromium': 'Chromium'
        }

        browser_name = None
        for browser_key, name in browsers.items():
            if browser_key in process_lower:
                browser_name = name
                break

        # If not found in process, check title
        if not browser_name:
            for browser_key, name in browsers.items():
                if browser_key in title_lower or name.lower() in title_lower:
                    browser_name = name
                    break

        if browser_name:
            # Check for known websites FIRST (before extracting page title)
            # AI websites - check multiple patterns
            if any(ai in title_lower for ai in ['chatgpt', 'chat.openai', 'openai.com', 'chat gpt']):
                return 'ChatGPT', 'ai'
            elif any(ai in title_lower for ai in ['claude', 'anthropic', 'claude.ai']):
                return 'Claude AI', 'ai'
            elif any(ai in title_lower for ai in ['gemini', 'bard', 'gemini.google']):
                return 'Google Gemini', 'ai'
            elif any(ai in title_lower for ai in ['copilot', 'copilot.microsoft']):
                return 'Microsoft Copilot', 'ai'
            elif any(ai in title_lower for ai in ['perplexity', 'perplexity.ai']):
                return 'Perplexity AI', 'ai'
            elif any(ai in title_lower for ai in ['poe.com', 'quora poe']):
                return 'Poe AI', 'ai'
            elif any(ai in title_lower for ai in ['huggingface', 'hugging face', 'chat.huggingface']):
                return 'HuggingFace', 'ai'
            elif any(ai in title_lower for ai in ['character.ai', 'character ai', 'c.ai']):
                return 'Character AI', 'ai'
            elif 'youtube' in title_lower:
                return 'YouTube', 'browser'
            elif 'meet.google' in title_lower or 'google meet' in title_lower:
                return 'Google Meet', 'meeting'
            elif 'zoom' in title_lower:
                return 'Zoom', 'meeting'
            elif 'teams' in title_lower:
                return 'Microsoft Teams', 'meeting'
            elif 'viber' in title_lower:
                return 'Viber', 'meeting'
            elif 'discord' in title_lower:
                return 'Discord', 'social'
            elif 'facebook' in title_lower:
                return 'Facebook', 'social'
            elif 'instagram' in title_lower:
                return 'Instagram', 'social'
            elif 'twitter' in title_lower or 'x.com' in title_lower:
                return 'Twitter/X', 'social'
            elif 'tiktok' in title_lower:
                return 'TikTok', 'social'
            elif 'netflix' in title_lower:
                return 'Netflix', 'entertainment'
            elif 'twitch' in title_lower:
                return 'Twitch', 'entertainment'
            elif 'spotify' in title_lower:
                return 'Spotify', 'entertainment'
            elif '9gag' in title_lower:
                return '9GAG', 'entertainment'
            elif 'reddit' in title_lower:
                return 'Reddit', 'social'
            elif 'gmail' in title_lower:
                return 'Gmail', 'email'
            elif 'google docs' in title_lower or 'docs.google' in title_lower:
                return 'Google Docs', 'productivity'
            elif 'google sheets' in title_lower:
                return 'Google Sheets', 'productivity'
            elif 'wikipedia' in title_lower:
                return 'Wikipedia', 'education'

            # Try to extract page title from window title
            # Common formats: "Page Title - Browser Name" or "Page Title — Browser Name"
            separators = [' - ', ' — ', ' – ', ' | ']
            page_title = title
            for sep in separators:
                if sep in title:
                    parts = title.rsplit(sep, 1)
                    if len(parts) == 2:
                        # Check if the second part is the browser name
                        if any(b.lower() in parts[1].lower() for b in browsers.values()):
                            page_title = parts[0].strip()
                            break

            # If we extracted a page title different from the full title
            if page_title != title and len(page_title) > 2:
                return f'{browser_name}: {page_title[:50]}', 'browser'
            else:
                return browser_name, 'browser'

        # Desktop apps
        if 'discord' in title_lower or 'discord' in process_lower:
            return 'Discord', 'social'
        elif 'spotify' in title_lower or 'spotify' in process_lower:
            return 'Spotify', 'entertainment'
        elif 'steam' in title_lower or 'steam' in process_lower:
            return 'Steam', 'gaming'
        elif 'minecraft' in title_lower:
            return 'Minecraft', 'gaming'
        elif 'fortnite' in title_lower:
            return 'Fortnite', 'gaming'
        elif 'roblox' in title_lower:
            return 'Roblox', 'gaming'
        elif 'league of legends' in title_lower or 'leagueclient' in process_lower:
            return 'League of Legends', 'gaming'
        elif 'valorant' in title_lower:
            return 'Valorant', 'gaming'
        elif 'word' in title_lower and 'microsoft' in title_lower:
            return 'Microsoft Word', 'productivity'
        elif 'excel' in title_lower:
            return 'Microsoft Excel', 'productivity'
        elif 'powerpoint' in title_lower:
            return 'PowerPoint', 'productivity'
        elif 'notepad' in title_lower or 'notepad' in process_lower:
            return 'Notepad', 'productivity'
        elif 'code' in process_lower or 'visual studio code' in title_lower:
            return 'VS Code', 'development'
        elif 'explorer' in process_lower:
            return 'File Explorer', 'system'

        # Default - use window title (truncated)
        return title[:60] if len(title) > 60 else title, 'other'

    def start_session(self, student_id, pin):
        """Start monitoring session on server"""
        server_url = self.config.get('server_url', '')
        device_id = self.config.get('device_id', '')

        if not server_url or not device_id:
            return False, "Not configured"

        try:
            response = requests.post(
                f"{server_url}/api/session/start",
                json={
                    'device_id': device_id,
                    'student_id': student_id,
                    'pin': pin,
                    'platform': 'windows'
                },
                timeout=10
            )

            if response.status_code == 200:
                data = response.json()
                if data.get('success'):
                    self.session_id = data.get('session_id')
                    self.auto_stop_minutes = data.get('auto_stop_minutes', 120)
                    self.session_start_time = time.time()
                    return True, "Session started"
                else:
                    return False, data.get('error', 'Invalid PIN')
            else:
                return False, f"Server error: {response.status_code}"
        except Exception as e:
            return False, str(e)

    def stop_session(self, pin):
        """Stop monitoring session"""
        server_url = self.config.get('server_url', '')
        device_id = self.config.get('device_id', '')

        if not server_url or not self.session_id:
            self.running = False
            return True, "Stopped"

        try:
            response = requests.post(
                f"{server_url}/api/session/end",
                json={
                    'device_id': device_id,
                    'session_id': self.session_id,
                    'pin': pin
                },
                timeout=10
            )

            self.running = False
            self.session_id = None
            return True, "Session stopped"
        except Exception as e:
            self.running = False
            return False, str(e)

    def log_window_usage(self, app_name, category, start_time, end_time):
        """Log window usage to pending logs"""
        if not app_name:
            return

        duration = int((end_time - start_time).total_seconds())
        if duration < 2:  # Skip very short usages
            return

        log = {
            'app_name': app_name,
            'app_package': f'windows.{category}',
            'opened_at': start_time.strftime('%Y-%m-%dT%H:%M:%S.000Z'),
            'closed_at': end_time.strftime('%Y-%m-%dT%H:%M:%S.000Z'),
            'duration_seconds': duration
        }

        self.pending_logs.append(log)
        print(f"Logged: {app_name} for {duration}s")

    def upload_logs(self):
        """Upload pending logs to server"""
        if not self.pending_logs or not self.session_id:
            return

        server_url = self.config.get('server_url', '')
        logs_to_upload = self.pending_logs.copy()
        self.pending_logs.clear()

        try:
            response = requests.post(
                f"{server_url}/api/log/batch",
                json={
                    'session_id': self.session_id,
                    'logs': logs_to_upload
                },
                timeout=10
            )

            if response.status_code == 200:
                print(f"Uploaded {len(logs_to_upload)} logs")
            else:
                # Put logs back for retry
                self.pending_logs = logs_to_upload + self.pending_logs
        except Exception as e:
            print(f"Upload failed: {e}")
            self.pending_logs = logs_to_upload + self.pending_logs

    def get_remaining_time(self):
        """Get remaining time in seconds"""
        if not self.session_start_time:
            return 0
        elapsed = time.time() - self.session_start_time
        remaining = (self.auto_stop_minutes * 60) - elapsed
        return max(0, int(remaining))

    def check_session_status(self):
        """Check if session is still active on server"""
        server_url = self.config.get('server_url', '')
        if not server_url or not self.session_id:
            print(f"Cannot check status: server_url={server_url}, session_id={self.session_id}")
            return True  # Assume active if can't check

        try:
            url = f"{server_url}/api/session/status/{self.session_id}"
            print(f"Checking session status: {url}")
            response = requests.get(url, timeout=5)
            print(f"Status response: {response.status_code}")
            if response.status_code == 200:
                data = response.json()
                is_active = data.get('is_active', True)
                print(f"Session is_active: {is_active}")
                return is_active
        except Exception as e:
            print(f"Error checking session status: {e}")
        return True  # Assume active on network error

    def monitor_loop(self):
        """Main monitoring loop"""
        last_upload = time.time()
        last_status_check = time.time()

        while self.running:
            # Check session status on server every 30 seconds
            if time.time() - last_status_check >= 30:
                if not self.check_session_status():
                    print("Session ended by server/tutor")
                    self.running = False  # Stop the loop
                    if self.on_auto_stop:
                        self.on_auto_stop()
                    break
                last_status_check = time.time()

            # Check auto-stop timer
            if self.session_start_time:
                elapsed = time.time() - self.session_start_time
                if elapsed >= self.auto_stop_minutes * 60:
                    print("Auto-stop timer reached")
                    if self.on_auto_stop:
                        self.on_auto_stop()
                    break

            try:
                title = self.get_active_window_title()
                process = self.get_process_name()
                app_name, category = self.categorize_window(title, process)

                now = datetime.now(timezone.utc)

                # Window changed
                if app_name != self.current_window:
                    # Log previous window
                    if self.current_window and self.current_window_start:
                        log_start = self.last_heartbeat or self.current_window_start
                        self.log_window_usage(
                            self.current_window,
                            'app',
                            log_start,
                            now
                        )

                    # Track new window
                    self.current_window = app_name
                    self.current_window_start = now
                    self.last_heartbeat = None

                # Heartbeat - log current window every 15 seconds
                elif self.current_window and self.current_window_start:
                    if not self.last_heartbeat:
                        if (now - self.current_window_start).total_seconds() >= 15:
                            self.log_window_usage(
                                self.current_window,
                                'app',
                                self.current_window_start,
                                now
                            )
                            self.last_heartbeat = now
                    elif (now - self.last_heartbeat).total_seconds() >= 15:
                        self.log_window_usage(
                            self.current_window,
                            'app',
                            self.last_heartbeat,
                            now
                        )
                        self.last_heartbeat = now

                # Upload logs every 10 seconds
                if time.time() - last_upload >= 10:
                    self.upload_logs()
                    last_upload = time.time()

            except Exception as e:
                print(f"Monitor error: {e}")

            time.sleep(2)  # Check every 2 seconds

        # Final upload when stopping
        if self.current_window and self.current_window_start:
            log_start = self.last_heartbeat or self.current_window_start
            self.log_window_usage(
                self.current_window,
                'app',
                log_start,
                datetime.now(timezone.utc)
            )
        self.upload_logs()

    def start_monitoring(self):
        """Start the monitoring thread"""
        if self.running:
            return

        self.running = True
        self.monitor_thread = threading.Thread(target=self.monitor_loop, daemon=True)
        self.monitor_thread.start()

    def stop_monitoring(self):
        """Stop monitoring"""
        self.running = False


def register_device(server_url, student_id):
    """Register this device with the server"""
    import uuid
    device_id = str(uuid.uuid4())[:8]

    try:
        response = requests.post(
            f"{server_url}/api/device/register",
            json={
                'student_id': int(student_id),
                'device_id': device_id,
                'device_name': f"Windows PC ({os.environ.get('COMPUTERNAME', 'Unknown')})",
                'platform': 'windows'
            },
            timeout=10
        )

        if response.status_code == 200:
            data = response.json()
            return True, data.get('student_name', 'Unknown'), device_id
        else:
            return False, response.json().get('error', 'Registration failed'), None
    except Exception as e:
        return False, str(e), None


if __name__ == '__main__':
    # Simple test
    monitor = WindowMonitor()
    print("Active window:", monitor.get_active_window_title())
