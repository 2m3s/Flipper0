// pm2: `pm2 start ecosystem.config.js`. Settings come from server/.env.
module.exports = {
  apps: [
    {
      name: "flipper0",
      script: "./src/server.js",
      cwd: __dirname,
      interpreter: "node",
      autorestart: true,
      max_restarts: 20,
      restart_delay: 5000,
      env: { NODE_ENV: "production" }
    }
  ]
};
