const express = require('express');
const cors = require('cors');
const bcrypt = require('bcryptjs');
const fs = require('fs');
const path = require('path');

const app = express();
const PORT = process.env.PORT || 3000;

// Middleware
app.use(cors());
app.use(express.json());

// No cache for HTML files
app.use((req, res, next) => {
  if (req.path.endsWith('.html') || req.path === '/') {
    res.setHeader('Cache-Control', 'no-store, no-cache, must-revalidate');
    res.setHeader('Pragma', 'no-cache');
    res.setHeader('Expires', '0');
  }
  next();
});

// Serve dashboard static files
app.use(express.static(path.join(__dirname, '..', 'dashboard')));

// Serve downloads folder
app.use('/downloads', express.static(path.join(__dirname, '..', 'downloads')));

// ============ JSON FILE DATABASE ============

const DB_FILE = path.join(__dirname, 'database.json');

// Initialize or load database
function loadDB() {
  if (fs.existsSync(DB_FILE)) {
    return JSON.parse(fs.readFileSync(DB_FILE, 'utf8'));
  }
  return {
    students: [],
    sessions: [],
    app_logs: [],
    tutor: null,
    class_pins: null
  };
}

function saveDB(db) {
  fs.writeFileSync(DB_FILE, JSON.stringify(db, null, 2));
}

// Initialize
let db = loadDB();

// Create default tutor if not exists
if (!db.tutor) {
  db.tutor = {
    username: 'admin',
    password_hash: bcrypt.hashSync('admin123', 10)
  };
  saveDB(db);
  console.log('Default tutor created - username: admin, password: admin123');
}

// Helper to generate IDs
function nextId(array) {
  if (array.length === 0) return 1;
  return Math.max(...array.map(item => item.id)) + 1;
}

// ============ TUTOR ENDPOINTS ============

// Tutor login
app.post('/api/tutor/login', (req, res) => {
  const { username, password } = req.body;

  if (!db.tutor || db.tutor.username !== username || !bcrypt.compareSync(password, db.tutor.password_hash)) {
    return res.status(401).json({ error: 'Invalid credentials' });
  }

  res.json({ success: true, message: 'Login successful' });
});

// ============ CLASS PIN ENDPOINTS ============

// Generate random 4-digit PIN
function generatePin() {
  return Math.floor(1000 + Math.random() * 9000).toString();
}

// Generate new class PINs
app.post('/api/class-pins/generate', (req, res) => {
  let startPin = generatePin();
  let stopPin = generatePin();

  // Ensure they're different
  while (stopPin === startPin) {
    stopPin = generatePin();
  }

  db.class_pins = {
    start_pin: startPin,
    stop_pin: stopPin,
    created_at: new Date().toISOString()
  };

  saveDB(db);

  res.json({
    success: true,
    start_pin: startPin,
    stop_pin: stopPin,
    created_at: db.class_pins.created_at
  });
});

// Get current class PINs
app.get('/api/class-pins', (req, res) => {
  if (!db.class_pins) {
    return res.json({ start_pin: null, stop_pin: null });
  }
  res.json(db.class_pins);
});

// Verify stop PIN (for app close protection)
app.post('/api/pin/verify-stop', (req, res) => {
  const { pin } = req.body;

  if (!db.class_pins || !db.class_pins.stop_pin) {
    return res.json({ valid: false, error: 'No PIN configured' });
  }

  if (pin === db.class_pins.stop_pin) {
    return res.json({ valid: true });
  }

  res.json({ valid: false, error: 'Invalid PIN' });
});

// ============ STUDENT ENDPOINTS ============

// Get all students
app.get('/api/students', (req, res) => {
  const students = db.students.map(s => ({
    id: s.id,
    name: s.name,
    email: s.email,
    device_id: s.device_id,
    auto_stop_minutes: s.auto_stop_minutes || 120,
    created_at: s.created_at
  }));
  res.json(students);
});

// Add new student
app.post('/api/students', (req, res) => {
  const { name, email, password, auto_stop_minutes } = req.body;

  if (!name || !email || !password) {
    return res.status(400).json({ error: 'Name, email and password required' });
  }

  // Check if email already exists
  if (db.students.find(s => s.email === email)) {
    return res.status(400).json({ error: 'Email already registered' });
  }

  const student = {
    id: nextId(db.students),
    name,
    email,
    password_hash: bcrypt.hashSync(password, 10),
    device_id: null,
    auto_stop_minutes: auto_stop_minutes || 120,
    created_at: new Date().toISOString()
  };

  db.students.push(student);
  saveDB(db);

  res.json({ success: true, student_id: student.id });
});

// Student login (from app)
app.post('/api/student/login', (req, res) => {
  const { email, password, device_id, device_name, platform } = req.body;

  if (!email || !password) {
    return res.status(400).json({ error: 'Email and password required' });
  }

  const student = db.students.find(s => s.email === email);
  if (!student || !bcrypt.compareSync(password, student.password_hash)) {
    return res.status(401).json({ error: 'Invalid email or password' });
  }

  // Update device info
  student.device_id = device_id;
  student.device_name = device_name || (platform === 'windows' ? 'Windows PC' : 'Android Phone');
  student.platform = platform || 'android';
  saveDB(db);

  res.json({
    success: true,
    student_id: student.id,
    student_name: student.name,
    auto_stop_minutes: student.auto_stop_minutes || 120
  });
});

// Delete student
app.delete('/api/students/:id', (req, res) => {
  const id = parseInt(req.params.id);
  db.students = db.students.filter(s => s.id !== id);
  saveDB(db);
  res.json({ success: true });
});

// Auto-cleanup expired sessions
function cleanupExpiredSessions() {
  const now = new Date();
  let changed = false;

  db.sessions.forEach(s => {
    if (s.is_active && s.auto_stop_at && new Date(s.auto_stop_at) < now) {
      s.is_active = false;
      s.ended_at = s.auto_stop_at;
      s.auto_ended = true;
      changed = true;
    }
  });

  if (changed) saveDB(db);
}

// Get all sessions with student names
app.get('/api/sessions', (req, res) => {
  // Cleanup expired sessions first
  cleanupExpiredSessions();

  const sessions = db.sessions.map(s => {
    const student = db.students.find(st => st.id === s.student_id);
    return {
      ...s,
      student_name: student ? student.name : 'Unknown'
    };
  }).sort((a, b) => new Date(b.started_at) - new Date(a.started_at));

  res.json(sessions);
});

// Get logs for a specific session
app.get('/api/sessions/:sessionId/logs', (req, res) => {
  const sessionId = parseInt(req.params.sessionId);
  const logs = db.app_logs
    .filter(l => l.session_id === sessionId)
    .sort((a, b) => new Date(a.opened_at) - new Date(b.opened_at));
  res.json(logs);
});

// Get all logs for dashboard
app.get('/api/logs', (req, res) => {
  const logs = db.app_logs.map(l => {
    const student = db.students.find(s => s.id === l.student_id);
    const session = db.sessions.find(s => s.id === l.session_id);
    return {
      ...l,
      student_name: student ? student.name : 'Unknown',
      session_start: session ? session.started_at : null
    };
  }).sort((a, b) => new Date(b.opened_at) - new Date(a.opened_at))
    .slice(0, 500);

  res.json(logs);
});

// Get summary per student
app.get('/api/summary/:studentId', (req, res) => {
  const studentId = parseInt(req.params.studentId);

  const studentLogs = db.app_logs.filter(l => l.student_id === studentId);

  const summary = {};
  studentLogs.forEach(log => {
    if (!summary[log.app_name]) {
      summary[log.app_name] = { total_seconds: 0, times_opened: 0 };
    }
    summary[log.app_name].total_seconds += log.duration_seconds || 0;
    summary[log.app_name].times_opened += 1;
  });

  const result = Object.entries(summary).map(([app_name, data]) => ({
    app_name,
    ...data
  })).sort((a, b) => b.total_seconds - a.total_seconds);

  res.json(result);
});

// ============ DEVICE ENDPOINTS (Android & Windows) ============

// Register device
app.post('/api/device/register', (req, res) => {
  const { student_id, device_id, device_name, platform } = req.body;

  const student = db.students.find(s => s.id === student_id);
  if (!student) {
    return res.status(404).json({ error: 'Student not found' });
  }

  student.device_id = device_id;
  student.device_name = device_name || (platform === 'windows' ? 'Windows PC' : 'Android Phone');
  student.platform = platform || 'android';
  saveDB(db);

  res.json({ success: true, student_name: student.name });
});

// Get student by device ID
app.get('/api/device/:deviceId', (req, res) => {
  const student = db.students.find(s => s.device_id === req.params.deviceId);
  if (!student) {
    return res.status(404).json({ error: 'Device not registered' });
  }
  res.json({ student_id: student.id, student_name: student.name });
});

// Start monitoring session
app.post('/api/session/start', (req, res) => {
  const { device_id, parent_pin, pin, platform } = req.body;
  const userPin = parent_pin || pin || '';  // Support both field names

  const student = db.students.find(s => s.device_id === device_id);
  if (!student) {
    return res.status(404).json({ error: 'Device not registered' });
  }

  // Check against class start PIN
  if (!db.class_pins || !db.class_pins.start_pin) {
    return res.status(400).json({ error: 'No class PIN generated. Ask tutor to generate PIN.' });
  }

  if (!userPin || userPin !== db.class_pins.start_pin) {
    return res.status(401).json({ error: 'Invalid PIN' });
  }

  // End any existing active session
  db.sessions.forEach(s => {
    if (s.student_id === student.id && s.is_active) {
      s.is_active = false;
      s.ended_at = new Date().toISOString();
    }
  });

  // Start new session with auto-stop time
  const autoStopMinutes = student.auto_stop_minutes || 120;
  const session = {
    id: nextId(db.sessions),
    student_id: student.id,
    started_at: new Date().toISOString(),
    ended_at: null,
    is_active: true,
    auto_stop_at: new Date(Date.now() + autoStopMinutes * 60 * 1000).toISOString(),
    platform: platform || student.platform || 'android'
  };

  db.sessions.push(session);
  saveDB(db);

  res.json({
    success: true,
    session_id: session.id,
    student_id: student.id,
    student_name: student.name,
    auto_stop_minutes: autoStopMinutes
  });
});

// End monitoring session
app.post('/api/session/end', (req, res) => {
  const { device_id, parent_pin, pin, session_id } = req.body;
  const userPin = parent_pin || pin || '';  // Support both field names

  const student = db.students.find(s => s.device_id === device_id);
  if (!student) {
    return res.status(404).json({ error: 'Device not registered' });
  }

  // Check against class stop PIN
  if (!db.class_pins || !db.class_pins.stop_pin) {
    return res.status(400).json({ error: 'No class PIN generated' });
  }

  if (!userPin || userPin !== db.class_pins.stop_pin) {
    return res.status(401).json({ error: 'Invalid PIN' });
  }

  const session = db.sessions.find(s => s.id === session_id);
  if (session) {
    session.is_active = false;
    session.ended_at = new Date().toISOString();
    saveDB(db);
  }

  res.json({ success: true });
});

// Force-end session (tutor terminates from dashboard, no PIN needed)
app.post('/api/session/force-end', (req, res) => {
  const { session_id } = req.body;

  const session = db.sessions.find(s => s.id === session_id);
  if (!session) {
    return res.status(404).json({ error: 'Session not found' });
  }

  session.is_active = false;
  session.ended_at = new Date().toISOString();
  session.force_ended = true; // Mark as force-ended by tutor
  saveDB(db);

  res.json({ success: true, message: 'Session terminated' });
});

// Auto-end session (called by app when timer expires, no PIN needed)
app.post('/api/session/auto-end', (req, res) => {
  const { session_id, device_id } = req.body;

  const session = db.sessions.find(s => s.id === session_id);
  if (!session) {
    return res.status(404).json({ error: 'Session not found' });
  }

  // Verify device owns this session
  const student = db.students.find(s => s.id === session.student_id);
  if (!student || student.device_id !== device_id) {
    return res.status(401).json({ error: 'Unauthorized' });
  }

  session.is_active = false;
  session.ended_at = new Date().toISOString();
  session.auto_ended = true; // Mark as auto-ended
  saveDB(db);

  res.json({ success: true, auto_ended: true });
});

// Log app usage
app.post('/api/log', (req, res) => {
  const { session_id, student_id, app_package, app_name, opened_at, closed_at, duration_seconds } = req.body;

  const session = db.sessions.find(s => s.id === session_id && s.is_active);
  if (!session) {
    return res.status(400).json({ error: 'Session not active' });
  }

  const log = {
    id: nextId(db.app_logs),
    session_id,
    student_id,
    app_package,
    app_name,
    opened_at,
    closed_at,
    duration_seconds: duration_seconds || 0
  };

  db.app_logs.push(log);
  saveDB(db);

  res.json({ success: true });
});

// Batch log
app.post('/api/log/batch', (req, res) => {
  const { session_id, logs } = req.body;

  const session = db.sessions.find(s => s.id === session_id && s.is_active);
  if (!session) {
    return res.status(400).json({ error: 'Session not active' });
  }

  logs.forEach(log => {
    db.app_logs.push({
      id: nextId(db.app_logs),
      session_id,
      student_id: session.student_id,
      app_package: log.app_package,
      app_name: log.app_name,
      opened_at: log.opened_at,
      closed_at: log.closed_at,
      duration_seconds: log.duration_seconds || 0
    });
  });

  saveDB(db);
  res.json({ success: true, count: logs.length });
});

// Session status
app.get('/api/session/status/:sessionId', (req, res) => {
  const session = db.sessions.find(s => s.id === parseInt(req.params.sessionId));
  res.json(session || { error: 'Session not found' });
});

// ============ ADMIN ENDPOINTS ============

// Clear all sessions and logs (keeps students and active sessions)
app.post('/api/admin/clear', (req, res) => {
  // Keep active sessions, only clear ended ones
  const activeSessions = db.sessions.filter(s => s.is_active);
  const activeSessionIds = activeSessions.map(s => s.id);

  // Keep logs for active sessions
  db.app_logs = db.app_logs.filter(l => activeSessionIds.includes(l.session_id));
  db.sessions = activeSessions;

  saveDB(db);
  res.json({ success: true, message: 'Cleared old sessions and logs. Active sessions preserved.' });
});

// Clear everything including students
app.post('/api/admin/reset', (req, res) => {
  db.students = [];
  db.sessions = [];
  db.app_logs = [];
  saveDB(db);
  res.json({ success: true, message: 'All data reset' });
});

// ============ TEST ENDPOINTS ============

// Add test data for demonstration
app.post('/api/test/create-demo', (req, res) => {
  // Create test student if not exists
  let testStudent = db.students.find(s => s.name === 'Test Student');
  if (!testStudent) {
    testStudent = {
      id: nextId(db.students),
      name: 'Test Student',
      device_id: 'test-device-123',
      parent_pin_hash: bcrypt.hashSync('1234', 10),
      created_at: new Date().toISOString()
    };
    db.students.push(testStudent);
  }

  // Create test session
  const session = {
    id: nextId(db.sessions),
    student_id: testStudent.id,
    started_at: new Date(Date.now() - 3600000).toISOString(), // 1 hour ago
    ended_at: null,
    is_active: true
  };
  db.sessions.push(session);

  // Create test logs
  const testLogs = [
    { app_package: 'com.google.android.apps.meetings', app_name: 'Google Meet', duration: 1800 },
    { app_package: 'com.openai.chatgpt', app_name: 'ChatGPT', duration: 300 },
    { app_package: 'com.google.android.apps.meetings', app_name: 'Google Meet', duration: 1200 },
    { app_package: 'com.android.chrome', app_name: 'Chrome', duration: 180 },
    { app_package: 'com.google.android.apps.meetings', app_name: 'Google Meet', duration: 900 },
  ];

  let timeOffset = 3600000; // Start 1 hour ago
  testLogs.forEach(log => {
    const opened = new Date(Date.now() - timeOffset);
    const closed = new Date(opened.getTime() + log.duration * 1000);
    timeOffset -= log.duration * 1000;

    db.app_logs.push({
      id: nextId(db.app_logs),
      session_id: session.id,
      student_id: testStudent.id,
      app_package: log.app_package,
      app_name: log.app_name,
      opened_at: opened.toISOString(),
      closed_at: closed.toISOString(),
      duration_seconds: log.duration
    });
  });

  saveDB(db);
  res.json({ success: true, message: 'Demo data created', session_id: session.id });
});

// ============ START SERVER ============

app.listen(PORT, () => {
  console.log(`\n========================================`);
  console.log(`  Class Monitor Backend Running`);
  console.log(`========================================`);
  console.log(`  API: http://localhost:${PORT}`);
  console.log(`  Dashboard: Open dashboard/index.html`);
  console.log(`\n  Default login:`);
  console.log(`  Username: admin`);
  console.log(`  Password: admin123`);
  console.log(`\n  Create test data:`);
  console.log(`  POST http://localhost:${PORT}/api/test/create-demo`);
  console.log(`========================================\n`);
});
