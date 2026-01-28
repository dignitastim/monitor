"""
Class Monitor - Windows Desktop App
GUI Application with System Tray
"""

import json
import os
import sys
import threading
import tkinter as tk
from tkinter import ttk, messagebox
from pathlib import Path

# Add parent directory to path
sys.path.insert(0, str(Path(__file__).parent))

from monitor import WindowMonitor, register_device

# Try to import pystray for system tray (optional)
try:
    import pystray
    from PIL import Image, ImageDraw
    HAS_TRAY = True
except ImportError:
    HAS_TRAY = False


class ClassMonitorApp:
    def __init__(self):
        self.monitor = WindowMonitor()
        self.root = None
        self.tray_icon = None
        self.is_monitoring = False
        self.timer_update_job = None

    def create_tray_icon(self):
        """Create system tray icon"""
        if not HAS_TRAY:
            return None

        # Create a simple icon
        size = 64
        image = Image.new('RGB', (size, size), color='#000000')
        draw = ImageDraw.Draw(image)
        # Draw gold circle
        draw.ellipse([8, 8, size-8, size-8], fill='#d4af37')
        # Draw "C" letter
        draw.text((22, 15), "C", fill='#000000')

        return image

    def show_window(self, icon=None, item=None):
        """Show the main window"""
        if self.root:
            self.root.deiconify()
            self.root.lift()

    def quit_app(self, icon=None, item=None):
        """Quit the application"""
        # If monitoring is active, require stop PIN to close
        if self.is_monitoring:
            if self.root:
                self.root.after(0, self._show_close_pin_dialog)
            return  # Don't quit yet

        self._do_quit()

    def _do_quit(self):
        """Actually quit the application"""
        if self.tray_icon:
            self.tray_icon.stop()

        if self.root:
            self.root.quit()
            self.root.destroy()

        sys.exit(0)

    def _show_close_pin_dialog(self):
        """Show dialog requiring PIN to close while monitoring"""
        self.show_window()  # Make sure window is visible

        dialog = tk.Toplevel(self.root)
        dialog.title("PIN potreban")
        dialog.geometry("300x180")
        dialog.configure(bg='#000000')
        dialog.resizable(False, False)
        dialog.transient(self.root)
        dialog.grab_set()

        # Center
        dialog.update_idletasks()
        x = (dialog.winfo_screenwidth() - 300) // 2
        y = (dialog.winfo_screenheight() - 180) // 2
        dialog.geometry(f"+{x}+{y}")

        # Allow closing dialog with X (same as cancel)
        dialog.protocol("WM_DELETE_WINDOW", dialog.destroy)

        tk.Label(
            dialog,
            text="Praćenje je aktivno!",
            font=("Segoe UI", 12, "bold"),
            fg="#ef4444",
            bg="#000000"
        ).pack(pady=(20, 5))

        tk.Label(
            dialog,
            text="Unesite STOP PIN za zatvaranje:",
            font=("Segoe UI", 10),
            fg="#aaaaaa",
            bg="#000000"
        ).pack(pady=(0, 10))

        pin_entry = tk.Entry(
            dialog,
            font=("Segoe UI", 14),
            bg="#111111",
            fg="#ffffff",
            insertbackground="#ffffff",
            relief='flat',
            justify='center',
            show='●',
            width=10
        )
        pin_entry.pack(pady=5)
        pin_entry.focus()

        error_label = tk.Label(
            dialog,
            text="",
            font=("Segoe UI", 9),
            fg="#ef4444",
            bg="#000000"
        )
        error_label.pack()

        def try_close():
            pin = pin_entry.get().strip()
            if not pin:
                error_label.config(text="Unesite PIN")
                return

            # Verify PIN with server
            import requests
            server_url = self.monitor.config.get('server_url', '')
            try:
                response = requests.post(
                    f"{server_url}/api/pin/verify-stop",
                    json={'pin': pin},
                    timeout=5
                )
                data = response.json()
                if response.status_code == 200 and data.get('valid'):
                    dialog.destroy()
                    self.stop_monitoring_forced(pin)
                    self._do_quit()
                else:
                    error_msg = data.get('error', 'Pogrešan PIN')
                    error_label.config(text=error_msg)
                    pin_entry.delete(0, 'end')
            except requests.exceptions.ConnectionError:
                error_label.config(text="Server nije dostupan")
            except Exception as e:
                error_label.config(text=f"Greška: {str(e)[:30]}")

        btn_frame = tk.Frame(dialog, bg='#000000')
        btn_frame.pack(pady=10)

        tk.Button(
            btn_frame,
            text="Potvrdi",
            font=("Segoe UI", 11, "bold"),
            bg="#d4af37",
            fg="#000000",
            relief='flat',
            cursor='hand2',
            width=10,
            command=try_close
        ).pack(side='left', padx=5)

        tk.Button(
            btn_frame,
            text="Odustani",
            font=("Segoe UI", 11),
            bg="#333333",
            fg="#ffffff",
            relief='flat',
            cursor='hand2',
            width=10,
            command=dialog.destroy
        ).pack(side='left', padx=5)

        pin_entry.bind('<Return>', lambda e: try_close())

    def stop_monitoring_forced(self, pin):
        """Force stop monitoring and end session on server (used after PIN verified in close dialog)"""
        # End session on server
        import requests
        server_url = self.monitor.config.get('server_url', '')
        device_id = self.monitor.config.get('device_id', '')
        session_id = self.monitor.session_id

        if server_url and session_id:
            try:
                requests.post(
                    f"{server_url}/api/session/end",
                    json={
                        'device_id': device_id,
                        'session_id': session_id,
                        'pin': pin
                    },
                    timeout=5
                )
            except:
                pass  # Still quit even if server call fails

        self.monitor.stop_monitoring()
        self.monitor.session_id = None
        self.is_monitoring = False
        if self.timer_update_job:
            self.root.after_cancel(self.timer_update_job)
            self.timer_update_job = None

    def hide_to_tray(self):
        """Hide window to system tray"""
        if HAS_TRAY and self.tray_icon:
            self.root.withdraw()
        else:
            self.root.iconify()

    def on_close_attempt(self):
        """Handle window close attempt (X button) - just minimize to tray"""
        self.hide_to_tray()

    def setup_tray(self):
        """Setup system tray icon"""
        if not HAS_TRAY:
            return

        icon_image = self.create_tray_icon()

        menu = pystray.Menu(
            pystray.MenuItem("Show", self.show_window, default=True),
            pystray.MenuItem("Quit", self.quit_app)
        )

        self.tray_icon = pystray.Icon(
            "ClassMonitor",
            icon_image,
            "Class Monitor",
            menu
        )

        # Run tray icon in background thread
        tray_thread = threading.Thread(target=self.tray_icon.run, daemon=True)
        tray_thread.start()

    def update_timer(self):
        """Update the timer display"""
        if not self.is_monitoring:
            return

        # Check if monitor is still running (might have been stopped by server)
        if not self.monitor.running:
            self._handle_auto_stop()
            return

        remaining = self.monitor.get_remaining_time()
        if remaining > 0:
            mins = remaining // 60
            secs = remaining % 60
            self.timer_label.config(text=f"Preostalo: {mins}m {secs}s")
            self.timer_update_job = self.root.after(1000, self.update_timer)
        else:
            self.timer_label.config(text="Vreme isteklo")

    def on_auto_stop(self):
        """Called when auto-stop timer expires"""
        self.root.after(0, self._handle_auto_stop)

    def _handle_auto_stop(self):
        """Handle auto-stop on main thread"""
        self.monitor.stop_monitoring()
        self.is_monitoring = False

        if self.timer_update_job:
            self.root.after_cancel(self.timer_update_job)
            self.timer_update_job = None

        self.update_status("NIJE AKTIVNO", "#666666")
        self.timer_label.config(text="")
        self.stop_btn.pack_forget()
        self.start_btn.pack(fill='x', pady=5)
        self.start_btn.config(state='normal', text='Pokreni praćenje')

        # Show window and notify
        self.show_window()
        messagebox.showinfo("Vreme isteklo", "Praćenje je automatski zaustavljeno jer je vreme isteklo.")

    def start_monitoring(self):
        """Start monitoring session"""
        pin = self.pin_entry.get().strip()

        if not pin:
            messagebox.showerror("Greška", "Unesite roditeljski PIN")
            return

        if not self.monitor.config.get('device_id'):
            messagebox.showerror("Greška", "Uređaj nije podešen")
            return

        # Start session on server
        self.start_btn.config(state='disabled', text='Povezivanje...')
        self.root.update()

        success, message = self.monitor.start_session(
            self.monitor.config.get('student_id'),
            pin
        )

        if success:
            self.is_monitoring = True
            self.monitor.on_auto_stop = self.on_auto_stop
            self.monitor.start_monitoring()
            self.update_status("AKTIVNO", "#22c55e")
            self.start_btn.pack_forget()
            self.stop_btn.pack(fill='x', pady=5)
            self.pin_entry.delete(0, 'end')

            # Start timer display
            self.update_timer()

            messagebox.showinfo("Uspešno", f"Praćenje pokrenuto!\nAutomatski se zaustavlja za {self.monitor.auto_stop_minutes} min.")
        else:
            messagebox.showerror("Greška", message)
            self.start_btn.config(state='normal', text='Pokreni praćenje')

    def stop_monitoring(self):
        """Stop monitoring session"""
        pin = self.pin_entry.get().strip()

        if not pin:
            messagebox.showerror("Greška", "Unesite roditeljski PIN za zaustavljanje")
            return

        self.stop_btn.config(state='disabled', text='Zaustavljanje...')
        self.root.update()

        self.monitor.stop_monitoring()
        success, message = self.monitor.stop_session(pin)

        self.is_monitoring = False

        # Cancel timer update
        if self.timer_update_job:
            self.root.after_cancel(self.timer_update_job)
            self.timer_update_job = None

        self.update_status("NIJE AKTIVNO", "#666666")
        self.timer_label.config(text="")
        self.stop_btn.pack_forget()
        self.start_btn.pack(fill='x', pady=5)
        self.start_btn.config(state='normal', text='Pokreni praćenje')
        self.stop_btn.config(state='normal', text='Zaustavi praćenje')
        self.pin_entry.delete(0, 'end')

        messagebox.showinfo("Uspešno", "Praćenje zaustavljeno!")

    def update_status(self, text, color):
        """Update status display"""
        self.status_label.config(text=text, fg=color)

    def show_setup(self):
        """Show setup dialog"""
        setup_window = tk.Toplevel(self.root)
        setup_window.title("Podešavanje")
        setup_window.geometry("400x300")
        setup_window.configure(bg='#000000')
        setup_window.resizable(False, False)
        setup_window.transient(self.root)
        setup_window.grab_set()

        # Center the window
        setup_window.update_idletasks()
        x = (setup_window.winfo_screenwidth() - 400) // 2
        y = (setup_window.winfo_screenheight() - 300) // 2
        setup_window.geometry(f"+{x}+{y}")

        # Title
        tk.Label(
            setup_window,
            text="Podešavanje uređaja",
            font=("Segoe UI", 16, "bold"),
            fg="#d4af37",
            bg="#000000"
        ).pack(pady=(20, 10))

        # Server URL
        tk.Label(
            setup_window,
            text="ADRESA SERVERA",
            font=("Segoe UI", 9),
            fg="#666666",
            bg="#000000"
        ).pack(anchor='w', padx=30)

        server_entry = tk.Entry(
            setup_window,
            font=("Segoe UI", 12),
            bg="#111111",
            fg="#ffffff",
            insertbackground="#ffffff",
            relief='flat',
            highlightthickness=1,
            highlightbackground="#333333"
        )
        server_entry.pack(fill='x', padx=30, pady=(5, 15))
        server_entry.insert(0, self.monitor.config.get('server_url', 'https://monitor.gledajlekcije.com'))

        # Student ID
        tk.Label(
            setup_window,
            text="ID UČENIKA",
            font=("Segoe UI", 9),
            fg="#666666",
            bg="#000000"
        ).pack(anchor='w', padx=30)

        student_entry = tk.Entry(
            setup_window,
            font=("Segoe UI", 12),
            bg="#111111",
            fg="#ffffff",
            insertbackground="#ffffff",
            relief='flat',
            highlightthickness=1,
            highlightbackground="#333333"
        )
        student_entry.pack(fill='x', padx=30, pady=(5, 15))

        # Status label
        status_label = tk.Label(
            setup_window,
            text="",
            font=("Segoe UI", 10),
            fg="#d4af37",
            bg="#000000"
        )
        status_label.pack(pady=5)

        def do_connect():
            server_url = server_entry.get().strip()
            student_id = student_entry.get().strip()

            if not server_url or not student_id:
                status_label.config(text="Popunite sva polja", fg="#ef4444")
                return

            status_label.config(text="Povezivanje...", fg="#d4af37")
            setup_window.update()

            success, result, device_id = register_device(server_url, student_id)

            if success:
                config = {
                    'server_url': server_url,
                    'student_id': int(student_id),
                    'student_name': result,
                    'device_id': device_id
                }
                self.monitor.save_config(config)
                self.update_student_info()
                messagebox.showinfo("Uspešno", f"Povezano sa učenikom: {result}")
                setup_window.destroy()
            else:
                status_label.config(text=result, fg="#ef4444")

        # Connect button
        connect_btn = tk.Button(
            setup_window,
            text="Poveži uređaj",
            font=("Segoe UI", 12, "bold"),
            bg="#d4af37",
            fg="#000000",
            relief='flat',
            cursor='hand2',
            command=do_connect
        )
        connect_btn.pack(fill='x', padx=30, pady=10)

    def update_student_info(self):
        """Update student info display"""
        config = self.monitor.config
        if config.get('student_name'):
            self.student_label.config(text=config['student_name'])
            self.setup_frame.pack_forget()
            self.main_frame.pack(fill='both', expand=True, padx=20, pady=10)
        else:
            self.main_frame.pack_forget()
            self.setup_frame.pack(fill='both', expand=True, padx=20, pady=10)

    def create_gui(self):
        """Create the main GUI"""
        self.root = tk.Tk()
        self.root.title("Class Monitor")
        self.root.geometry("380x620")
        self.root.configure(bg='#000000')
        self.root.resizable(False, False)

        # Center the window
        self.root.update_idletasks()
        x = (self.root.winfo_screenwidth() - 380) // 2
        y = (self.root.winfo_screenheight() - 500) // 2
        self.root.geometry(f"+{x}+{y}")

        # Handle window close - require PIN if monitoring
        self.root.protocol("WM_DELETE_WINDOW", self.on_close_attempt)

        # Header
        header_frame = tk.Frame(self.root, bg='#000000')
        header_frame.pack(fill='x', padx=20, pady=(20, 10))

        tk.Label(
            header_frame,
            text="Časovi Online",
            font=("Georgia", 20, "bold"),
            fg="#d4af37",
            bg="#000000"
        ).pack(side='left')

        settings_btn = tk.Button(
            header_frame,
            text="⚙",
            font=("Segoe UI", 14),
            bg="#111111",
            fg="#d4af37",
            relief='flat',
            cursor='hand2',
            command=self.show_setup
        )
        settings_btn.pack(side='right')

        tk.Label(
            self.root,
            text="Class Monitor - Windows",
            font=("Segoe UI", 11),
            fg="#888888",
            bg="#000000"
        ).pack()

        # Setup frame (shown when not configured)
        self.setup_frame = tk.Frame(self.root, bg='#111111', highlightthickness=1, highlightbackground='#222222')

        tk.Label(
            self.setup_frame,
            text="Podešavanje potrebno",
            font=("Segoe UI", 14, "bold"),
            fg="#d4af37",
            bg="#111111"
        ).pack(pady=(20, 10))

        tk.Label(
            self.setup_frame,
            text="Ovaj uređaj mora biti registrovan\nna serveru za praćenje.",
            font=("Segoe UI", 10),
            fg="#aaaaaa",
            bg="#111111"
        ).pack(pady=(0, 20))

        setup_btn = tk.Button(
            self.setup_frame,
            text="Podesi uređaj",
            font=("Segoe UI", 12, "bold"),
            bg="#d4af37",
            fg="#000000",
            relief='flat',
            cursor='hand2',
            command=self.show_setup
        )
        setup_btn.pack(fill='x', padx=20, pady=(0, 20))

        # Main frame (shown when configured)
        self.main_frame = tk.Frame(self.root, bg='#000000')

        # Student info card
        student_card = tk.Frame(self.main_frame, bg='#111111', highlightthickness=1, highlightbackground='#222222')
        student_card.pack(fill='x', pady=10)

        tk.Label(
            student_card,
            text="UČENIK",
            font=("Segoe UI", 9),
            fg="#666666",
            bg="#111111"
        ).pack(anchor='w', padx=15, pady=(15, 0))

        self.student_label = tk.Label(
            student_card,
            text="...",
            font=("Segoe UI", 16, "bold"),
            fg="#ffffff",
            bg="#111111"
        )
        self.student_label.pack(anchor='w', padx=15, pady=(0, 15))

        # Status card
        status_card = tk.Frame(self.main_frame, bg='#111111', highlightthickness=1, highlightbackground='#222222')
        status_card.pack(fill='x', pady=10)

        self.status_label = tk.Label(
            status_card,
            text="NIJE AKTIVNO",
            font=("Segoe UI", 18, "bold"),
            fg="#666666",
            bg="#111111"
        )
        self.status_label.pack(pady=(20, 5))

        self.timer_label = tk.Label(
            status_card,
            text="",
            font=("Segoe UI", 12),
            fg="#888888",
            bg="#111111"
        )
        self.timer_label.pack(pady=(0, 15))

        # PIN input card
        pin_card = tk.Frame(self.main_frame, bg='#111111', highlightthickness=1, highlightbackground='#222222')
        pin_card.pack(fill='x', pady=10)

        tk.Label(
            pin_card,
            text="RODITELJSKI PIN",
            font=("Segoe UI", 9),
            fg="#666666",
            bg="#111111"
        ).pack(anchor='w', padx=15, pady=(15, 5))

        self.pin_entry = tk.Entry(
            pin_card,
            font=("Segoe UI", 14),
            bg="#0a0a0a",
            fg="#ffffff",
            insertbackground="#ffffff",
            relief='flat',
            justify='center',
            show='●',
            highlightthickness=1,
            highlightbackground="#333333"
        )
        self.pin_entry.pack(fill='x', padx=15, pady=(0, 15))

        # Buttons
        self.start_btn = tk.Button(
            self.main_frame,
            text="Pokreni praćenje",
            font=("Segoe UI", 14, "bold"),
            bg="#d4af37",
            fg="#000000",
            relief='flat',
            cursor='hand2',
            height=2,
            command=self.start_monitoring
        )
        self.start_btn.pack(fill='x', pady=5)

        self.stop_btn = tk.Button(
            self.main_frame,
            text="Zaustavi praćenje",
            font=("Segoe UI", 14, "bold"),
            bg="#1a1a1a",
            fg="#ef4444",
            relief='flat',
            cursor='hand2',
            height=2,
            command=self.stop_monitoring
        )
        # stop_btn not packed initially

        # Footer
        tk.Label(
            self.root,
            text="Časovi Online",
            font=("Georgia", 10),
            fg="#444444",
            bg="#000000"
        ).pack(side='bottom', pady=15)

        # Show appropriate frame
        self.update_student_info()

        # Setup system tray
        self.setup_tray()

    def run(self):
        """Run the application"""
        self.create_gui()
        self.root.mainloop()


if __name__ == '__main__':
    app = ClassMonitorApp()
    app.run()
