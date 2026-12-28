package com.lemon.erp.modules.mes.service;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.lemon.erp.common.exception.BizException;
import com.lemon.erp.common.i18n.Messages;
import com.lemon.erp.common.result.PageResult;
import com.lemon.erp.framework.data.StatusTransitions;
import com.lemon.erp.framework.message.MessageCategory;
import com.lemon.erp.framework.message.MessageSender;
import com.lemon.erp.framework.security.SecurityUtils;
import com.lemon.erp.modules.mes.dto.QmsRequests;
import com.lemon.erp.modules.mes.dto.ServiceTicketRef;
import com.lemon.erp.modules.mes.entity.QmsCapa;
import com.lemon.erp.modules.mes.entity.QmsCapaStep;
import com.lemon.erp.modules.mes.entity.QmsNcr;
import com.lemon.erp.modules.mes.mapper.QmsCapaMapper;
import com.lemon.erp.modules.mes.mapper.QmsCapaStepMapper;
import com.lemon.erp.modules.mes.mapper.QmsNcrMapper;
import com.lemon.erp.modules.mes.model.CapaSource;
import com.lemon.erp.modules.mes.model.CapaStatus;
import com.lemon.erp.modules.wms.service.DocNoService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.stream.IntStream;

/**
 * 纠正预防（8D）：创建时生成 D1 ~ D8 步骤，各步骤填写内容并标记完成；全部完成后提交效果验证，
 * 验证有效关闭，无效退回处理中
 */
@Service
@RequiredArgsConstructor
public class QmsCapaService {

    /** 纠正预防单号的编码规则标识 */
    public static final String DOC_NO = "CP";
    /** 8D 步骤数 */
    private static final int STEPS = 8;

    private final QmsCapaMapper capaMapper;
    private final QmsCapaStepMapper stepMapper;
    private final QmsNcrMapper ncrMapper;
    private final DocNoService docNoService;
    private final MessageSender messageSender;

    public PageResult<QmsCapa> page(long current, long size, CapaStatus status, String keyword) {
        Page<QmsCapa> page = Page.of(current, size);
        capaMapper.selectPageList(page, status, keyword);
        return PageResult.of(page);
    }

    public QmsCapa detail(Long id) {
        QmsCapa capa = id == null ? null : capaMapper.selectDetail(id);
        if (capa == null) {
            throw new BizException("mes.error.capaDoesNotExist");
        }
        capa.setSteps(stepMapper.selectByCapa(id));
        return capa;
    }

    @Transactional
    public Long create(QmsRequests.Capa req) {
        return create(req, null);
    }

    /** 服务工单（客户投诉）发起 */
    @Transactional
    public Long createFromTicket(ServiceTicketRef ticket, QmsRequests.Capa req) {
        return create(req, ticket);
    }

    /** 服务工单发起的纠正预防单 */
    public List<QmsCapa> byTicket(Long ticketId) {
        return capaMapper.selectByTicket(ticketId);
    }

    private Long create(QmsRequests.Capa req, ServiceTicketRef ticket) {
        QmsCapa capa = new QmsCapa();
        if (ticket != null) {
            capa.setTicketId(ticket.id());
            capa.setTicketNo(ticket.ticketNo());
        }
        capa.setCapaNo(docNoService.next(DOC_NO));
        apply(capa, req);
        capa.setStatus(CapaStatus.OPEN);
        capa.setCreateBy(SecurityUtils.getUserId());
        capaMapper.insert(capa);
        stepMapper.insertBatch(IntStream.rangeClosed(1, STEPS).mapToObj(i -> {
            QmsCapaStep s = new QmsCapaStep();
            s.setCapaId(capa.getId());
            s.setStep("D" + i);
            s.setOwnerId(req.ownerId());
            return s;
        }).toList());
        messageSender.send(List.of(req.ownerId()), MessageSender.Message.of(MessageCategory.REMIND, "纠正预防待处理：" + capa.getCapaNo(), // i18n-ignore
                capa.getTitle() + "，要求 " + capa.getDueDate() + " 前完成", "/qms/capa")); // i18n-ignore
        return capa.getId();
    }

    @Transactional
    public void update(Long id, QmsRequests.Capa req) {
        QmsCapa capa = requireStatus(id, CapaStatus.OPEN, "mes.label.edit");
        apply(capa, req);
        capaMapper.updateById(capa);
    }

    /** 填写步骤：处理中才能修改 */
    @Transactional
    public void saveStep(Long id, Long stepId, QmsRequests.CapaStep req) {
        requireStatus(id, CapaStatus.OPEN, "mes.label.fillSteps");
        QmsCapaStep step = stepMapper.selectById(stepId);
        if (step == null || !step.getCapaId().equals(id)) {
            throw new BizException("mes.error.stepDoesNotBelongCapa");
        }
        boolean done = Boolean.TRUE.equals(req.done());
        if (done && (req.content() == null || req.content().isBlank())) {
            throw new BizException("mes.error.fillContentBeforeMarkingCompleted", step.getStep());
        }
        stepMapper.update(Wrappers.<QmsCapaStep>lambdaUpdate()
                .set(QmsCapaStep::getContent, req.content())
                .set(QmsCapaStep::getOwnerId, req.ownerId())
                .set(QmsCapaStep::getDone, done ? 1 : 0)
                .set(QmsCapaStep::getDoneDate, done ? (step.getDoneDate() != null ? step.getDoneDate() : LocalDate.now()) : null)
                .eq(QmsCapaStep::getId, stepId));
    }

    /** 提交效果验证：全部步骤完成后 */
    @Transactional
    public void submitVerify(Long id) {
        requireStatus(id, CapaStatus.OPEN, "mes.label.submitVerification");
        List<QmsCapaStep> steps = stepMapper.selectByCapa(id);
        List<String> undone = steps.stream().filter(s -> s.getDone() == null || s.getDone() != 1).map(QmsCapaStep::getStep).toList();
        if (!undone.isEmpty()) {
            throw new BizException("mes.error.stepsNotCompleted", String.join(Messages.get("mes.label.listSeparator"), undone));
        }
        StatusTransitions.change(capaMapper, QmsCapa::getId, id, QmsCapa::getStatus, CapaStatus.OPEN, CapaStatus.VERIFYING,
                "mes.error.capaStatusHasChangedRefreshTry");
    }

    /** 效果验证：有效关闭，无效退回处理中（保留验证说明） */
    @Transactional
    public void verify(Long id, QmsRequests.CapaVerify req) {
        requireStatus(id, CapaStatus.VERIFYING, "mes.label.verify");
        if (!StatusTransitions.tryChange(capaMapper, QmsCapa::getId, id, QmsCapa::getStatus, CapaStatus.VERIFYING,
                req.effective() ? CapaStatus.CLOSED : CapaStatus.OPEN,
                w -> w.set(QmsCapa::getVerifyResult, req.verifyResult())
                        .set(QmsCapa::getVerifiedBy, SecurityUtils.getUserId())
                        .set(QmsCapa::getVerifyTime, LocalDateTime.now()))) {
            throw new BizException("mes.error.capaStatusHasChangedRefreshTry");
        }
    }

    /** 删除：处理中的 */
    @Transactional
    public void delete(Long id) {
        requireStatus(id, CapaStatus.OPEN, "mes.label.delete");
        stepMapper.delete(Wrappers.<QmsCapaStep>lambdaQuery().eq(QmsCapaStep::getCapaId, id));
        capaMapper.deleteById(id);
    }

    // ---------------------------------------------------------------- 内部

    private void apply(QmsCapa capa, QmsRequests.Capa req) {
        if (req.source() == CapaSource.NCR) {
            QmsNcr ncr = req.ncrId() == null ? null : ncrMapper.selectById(req.ncrId());
            if (ncr == null) {
                throw new BizException("mes.error.selectSourceNcr");
            }
            capa.setNcrId(ncr.getId());
        } else {
            capa.setNcrId(null);
        }
        capa.setSource(req.source());
        capa.setTitle(req.title().trim());
        capa.setDescription(req.description());
        capa.setOwnerId(req.ownerId());
        capa.setDueDate(req.dueDate());
    }

    private QmsCapa requireStatus(Long id, CapaStatus status, String action) {
        QmsCapa capa = capaMapper.selectById(id);
        if (capa == null) {
            throw new BizException("mes.error.capaDoesNotExist");
        }
        if (capa.getStatus() != status) {
            throw new BizException("mes.error.currentCapaStatusDoesNotAllow", Messages.get(action));
        }
        return capa;
    }
}
