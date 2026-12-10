WITH s AS (
  SELECT section_key, section_no, chapter, act_id,
         row_number() OVER (PARTITION BY act_id, chapter ORDER BY nullif(regexp_replace(section_no,'[^0-9]','','g'),'')::int, section_no) pos,
         count(*) OVER (PARTITION BY act_id, chapter) n
  FROM law_section WHERE is_current)
SELECT section_key, pos, n, left(chapter,32) chapter FROM s
WHERE section_key IN ('BLA-2006:3@amend-2026','BLA-2006:148@original','BLA-2006:27@amend-2026','BLA-2006:5@original','BLA-2006:213@amend-2026','BLA-2006:100@original','BLA-2006:115@original','BLA-2006:46@amend-2026','BLA-2006:26@original','CA-1872:27@original','BLA-2006:123@amend-2013','BLA-2006:187@amend-2013','BLA-2006:149@original','BLA-2006:101@amend-2013','BLA-2006:102@original','BLA-2006:103@amend-2018','BLA-2006:108@amend-2018','BLA-2006:116@original','BLA-2006:118@amend-2026','BLA-2006:121@original','BLA-2006:126@original','BLA-2006:28@amend-2018','CA-1872:28@original','BLA-2006:33@amend-2013')
ORDER BY pos;
