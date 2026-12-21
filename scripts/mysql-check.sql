SELECT c.id AS hoi_thoai, c.kind AS loai,
       COUNT(m.id) AS so_tin_nhan,
       MAX(m.conversation_seq) AS thu_tu_cuoi
FROM safechat.conversations AS c
LEFT JOIN safechat.messages AS m ON m.conversation_id = c.id
GROUP BY c.id, c.kind
ORDER BY c.id;
