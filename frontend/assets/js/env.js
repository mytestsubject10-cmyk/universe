/**
 * Runtime environment config for the UniVerse frontend.
 *
 * This file is loaded BEFORE api.js / app.js on every page. It defines the
 * single source of truth for where the backend API lives.
 *
 * ── LOCAL DEVELOPMENT ──────────────────────────────────────────────
 * Leave BACKEND as 'http://localhost:8080' (the default below) when running
 * the Spring Boot backend on your own machine.
 *
 * ── PRODUCTION (Vercel + Railway) ──────────────────────────────────
 * After you deploy the backend to Railway, Railway gives you a public URL
 * that looks like:
 *     https://YOUR-BACKEND-NAME.up.railway.app
 *
 * Replace the value below with that URL. Do NOT add a trailing slash, and do
 * NOT add '/api' (the code appends '/api' itself).
 *
 * Example:
 *     BACKEND: 'https://university-backend-production.up.railway.app'
 */
window._ENV = {
  BACKEND: 'http://localhost:8080'
};
