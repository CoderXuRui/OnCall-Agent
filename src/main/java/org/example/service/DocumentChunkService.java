package org.example.service;

import org.example.config.DocumentChunkConfig;
import org.example.dto.DocumentChunk;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 文档分片服务
 * 负责将长文档切分为多个有语义完整性的小片段
 */
@Service
public class DocumentChunkService {

    private static final Logger logger = LoggerFactory.getLogger(DocumentChunkService.class);

    @Autowired
    private DocumentChunkConfig chunkConfig;

    /**
     * 智能分片文档
     * 优先按照标题、段落边界进行分割，保持语义完整性
     * 
     * @param content 文档内容
     * @param filePath 文件路径（用于日志）
     * @return 文档分片列表
     */
    public List<DocumentChunk> chunkDocument(String content, String filePath) {
        List<DocumentChunk> chunks = new ArrayList<>();

        if (content == null || content.trim().isEmpty()) {
            logger.warn("文档内容为空: {}", filePath);
            return chunks;
        }

        // 1. 首先尝试按标题分割（Markdown格式）
        List<Section> sections = splitByHeadings(content);
        
        // 2. 对每个章节进行进一步分片
        int globalChunkIndex = 0;
        for (Section section : sections) {
            List<DocumentChunk> sectionChunks = chunkSection(section, globalChunkIndex);
            chunks.addAll(sectionChunks);
            globalChunkIndex += sectionChunks.size();
        }

        logger.info("文档分片完成: {} -> {} 个分片", filePath, chunks.size());
        return chunks;
    }

    /**
     * 按照 Markdown 标题分割文档
     */
    private List<Section> splitByHeadings(String content) {
        // 创建一个新的ArrayList来存储分割后的章节
        List<Section> sections = new ArrayList<>();

        // 编译正则表达式模式，匹配Markdown标题格式：^代表行首，#{1,6}匹配1-6个井号，\\s+匹配至少一个空格，(.+)捕获标题文本
        Pattern headingPattern = Pattern.compile("^(#{1,6})\\s+(.+)$", Pattern.MULTILINE);
        // 使用编译好的模式创建Matcher对象，在content中查找匹配项
        Matcher matcher = headingPattern.matcher(content);

        // 记录上一次匹配结束的位置，初始为0
        int lastEnd = 0;
        // 存储当前章节的标题，初始为null
        String currentTitle = null;

        // 在内容中循环查找匹配的标题模式
        while (matcher.find()) {
            // 如果上一个匹配结束位置小于当前匹配开始位置，说明中间有内容需要保存
            if (lastEnd < matcher.start()) {
                // 截取上一个标题后到当前标题前的内容，并去除首尾空白字符
                String sectionContent = content.substring(lastEnd, matcher.start()).trim();
                // 如果截取的内容不为空，则添加新的章节
                if (!sectionContent.isEmpty()) {
                    // 创建Section对象，包含当前标题、截取内容和起始索引
                    sections.add(new Section(currentTitle, sectionContent, lastEnd));
                }
            }

            // 提取当前匹配的标题文本部分（第二个捕获组），并去除首尾空白字符
            currentTitle = matcher.group(2).trim();
            // 更新lastEnd为当前匹配的开始位置
            lastEnd = matcher.start();
        }

        // 查找结束后，如果还有剩余内容（从lastEnd到文档末尾），需要添加为最后一个章节
        if (lastEnd < content.length()) {
            // 截取剩余内容并去除首尾空白字符
            String sectionContent = content.substring(lastEnd).trim();
            // 如果截取的内容不为空，则添加章节
            if (!sectionContent.isEmpty()) {
                // 创建Section对象，使用当前标题、剩余内容和起始索引
                sections.add(new Section(currentTitle, sectionContent, lastEnd));
            }
        }

        // 如果sections列表仍为空（说明没有找到任何标题），将整个文档作为单个章节
        if (sections.isEmpty()) {
            // 创建Section对象，标题为null，内容为整个文档，起始索引为0
            sections.add(new Section(null, content, 0));
        }

        // 返回分割后的章节列表
        return sections;
    }

    /**
     * 对单个章节进行分片
     */

// 定义私有方法，接收Section对象和起始分片索引，返回DocumentChunk对象列表
    private List<DocumentChunk> chunkSection(Section section, int startChunkIndex) {
        // 创建一个新的ArrayList来存储分片结果
        List<DocumentChunk> chunks = new ArrayList<>();
        // 提取章节中的内容
        String content = section.content;
        // 提取章节中的标题
        String title = section.title;

        // 检查章节内容长度是否小于等于配置的最大尺寸
        if (content.length() <= chunkConfig.getMaxSize()) {
            // 创建一个新的DocumentChunk对象
            DocumentChunk chunk = new DocumentChunk(
                    content,                    // 分片内容
                    section.startIndex,         // 分片起始索引
                    section.startIndex + content.length(),  // 分片结束索引
                    startChunkIndex             // 分片序号
            );
            // 设置分片标题
            chunk.setTitle(title);
            // 将分片添加到列表中
            chunks.add(chunk);
            // 直接返回分片列表（因为内容较短，无需进一步分割）
            return chunks;
        }

        // 章节内容较长，需要进一步分片
        // 优先在段落边界分割
        // 将章节内容按段落分割成列表
        List<String> paragraphs = splitByParagraphs(content);

        // 创建StringBuilder用于构建当前分片内容
        StringBuilder currentChunk = new StringBuilder();
        // 初始化当前分片的起始索引为章节的起始索引
        int currentStartIndex = section.startIndex;
        // 初始化分片索引为传入的起始索引
        int chunkIndex = startChunkIndex;

        // 遍历所有段落
        for (String paragraph : paragraphs) {
            // 检查当前分片已有的内容加上新段落是否会超出最大尺寸
            if (currentChunk.length() > 0 &&
                    currentChunk.length() + paragraph.length() > chunkConfig.getMaxSize()) {

                // 当前分片即将超限，先保存当前分片
                // 获取当前分片内容并去除首尾空白字符
                String chunkContent = currentChunk.toString().trim();
                // 创建新的DocumentChunk对象
                DocumentChunk chunk = new DocumentChunk(
                        chunkContent,                           // 分片内容
                        currentStartIndex,                      // 分片起始索引
                        currentStartIndex + chunkContent.length(),  // 分片结束索引
                        chunkIndex++                            // 分片序号并递增
                );
                // 设置分片标题
                chunk.setTitle(title);
                // 将分片添加到列表中
                chunks.add(chunk);

                // 准备开始新分片，包含重叠部分以保持上下文连续性
                // 获取重叠文本（从当前分片内容的末尾提取）
                String overlap = getOverlapText(chunkContent);
                // 用重叠文本初始化新的分片内容
                currentChunk = new StringBuilder(overlap);
                // 更新当前分片的起始索引，考虑重叠部分的长度
                currentStartIndex = currentStartIndex + chunkContent.length() - overlap.length();
            }

            // 将当前段落添加到当前分片中，段落之间用两个换行符分隔
            currentChunk.append(paragraph).append("\n\n");
        }

        // 循环结束后，保存最后一个分片（可能不为空）
        if (currentChunk.length() > 0) {
            // 获取最后的分片内容并去除首尾空白字符
            String chunkContent = currentChunk.toString().trim();
            // 创建最后一个DocumentChunk对象
            DocumentChunk chunk = new DocumentChunk(
                    chunkContent,                           // 分片内容
                    currentStartIndex,                      // 分片起始索引
                    currentStartIndex + chunkContent.length(),  // 分片结束索引
                    chunkIndex                              // 分片序号
            );
            // 设置分片标题
            chunk.setTitle(title);
            // 将最后一个分片添加到列表中
            chunks.add(chunk);
        }

        // 返回分片结果列表
        return chunks;
    }

    /**
     * 按段落分割文本
     */
    private List<String> splitByParagraphs(String content) {
        List<String> paragraphs = new ArrayList<>();
        
        // 按双换行符分割段落
        String[] parts = content.split("\n\n+");
        for (String part : parts) {
            String trimmed = part.trim();
            if (!trimmed.isEmpty()) {
                paragraphs.add(trimmed);
            }
        }

        return paragraphs;
    }

    /**
     * 获取重叠文本
     * 从文本末尾提取指定长度的内容作为下一个分片的开头
     */
    private String getOverlapText(String text) {
        int overlapSize = Math.min(chunkConfig.getOverlap(), text.length());
        if (overlapSize <= 0) {
            return "";
        }

        // 从末尾提取重叠内容
        String overlap = text.substring(text.length() - overlapSize);
        
        // 尝试在句子边界截断（查找最后一个句号、问号、感叹号）
        int lastSentenceEnd = Math.max(
            overlap.lastIndexOf('。'),
            Math.max(overlap.lastIndexOf('？'), overlap.lastIndexOf('！'))
        );
        
        if (lastSentenceEnd > overlapSize / 2) {
            return overlap.substring(lastSentenceEnd + 1).trim();
        }

        return overlap.trim();
    }

    /**
     * 章节数据类
     */
    private static class Section {
        String title;
        String content;
        int startIndex;

        Section(String title, String content, int startIndex) {
            this.title = title;
            this.content = content;
            this.startIndex = startIndex;
        }
    }
}
