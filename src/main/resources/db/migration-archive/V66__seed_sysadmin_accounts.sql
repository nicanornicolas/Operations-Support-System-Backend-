INSERT INTO apiuser (username, email, loginpassword, locked, loginattempts)
VALUES
  ('Dan Komen', 'kipropd2@gmail.com', '$2a$10$NoAG7AygFio/1iOdahWUGeIxhYniIpptA5hGo0EC67ykYzGHB0dLK', false, 0),
  ('Benjamin Cheboi', 'benja.cheboi@gmail.com', '$2a$10$Q2MM0keeKrGQtkgTiAGK6en2Wh14lWe96b9KBzXedrjGTc5dc1aDq', false, 0)
ON CONFLICT (username) DO NOTHING;
